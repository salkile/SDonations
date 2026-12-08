package com.salkile.sdonations.skin;

import com.salkile.sdonations.api.skin.SkinRenderer;
import com.salkile.sdonations.config.SkinSettings;
import com.salkile.sdonations.util.SdLog;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Skin renderer with a bounded cache and a concurrency limit.
 *
 * <p>Behaviour:</p>
 * <ul>
 *   <li>lookups are asynchronous; the returned future never fails — an unreachable skin yields the
 *       configured placeholder so an announcement is never lost;</li>
 *   <li>the cache stores the face <b>as rows</b>, so chat can lay text beside it line by line;</li>
 *   <li>positive results are cached for a long time, failures only briefly;</li>
 *   <li>concurrent requests for the same player share one in-flight lookup;</li>
 *   <li><b>a failed lookup is retried in the background</b> and upgrades the cached placeholder as soon
 *       as the skin arrives. Without this, a single hiccup would pin the placeholder into every
 *       announcement for the whole negative TTL.</li>
 * </ul>
 */
public final class CachingSkinRenderer implements SkinRenderer, FaceRowSource {

    private static final int MAX_ENTRIES = 2000;
    private static final int RECOVERY_ATTEMPTS = 3;
    private static final long RECOVERY_STEP_MS = 5_000L;

    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();
    private final Map<String, CompletableFuture<List<Component>>> inFlight = new ConcurrentHashMap<>();
    private final Semaphore permits;
    private final ExecutorService executor;
    private final List<SkinSource> sources;
    private final SdLog log;
    private final MiniMessage miniMessage = MiniMessage.miniMessage();

    private volatile SkinSettings settings;

    public CachingSkinRenderer(SkinSettings settings, List<SkinSource> sources, ExecutorService executor, SdLog log) {
        this.settings = settings;
        this.sources = List.copyOf(sources);
        this.executor = executor;
        this.log = log;
        this.permits = new Semaphore(Math.max(1, settings.maxConcurrentLookups()));
    }

    public void applySettings(SkinSettings settings) {
        this.settings = settings;
    }

    /** A skin source that blocks; used by {@link #async(String, BlockingSource, ExecutorService, int)}. */
    @FunctionalInterface
    public interface BlockingSource {
        Optional<SkinData> fetch(String playerName, String playerUuid) throws Exception;
    }

    /**
     * Adapts a blocking source to the async interface.
     *
     * <p>The plugin configures sources that manage their own threading, because every lookup already runs
     * on this class' worker pool; the previous unconditional extra hop only added latency.</p>
     */
    public static SkinSource async(String name, BlockingSource blocking, ExecutorService executor, int timeoutMs) {
        return new SkinSource() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public CompletableFuture<Optional<SkinData>> fetch(String playerName, String playerUuid) {
                CompletableFuture<Optional<SkinData>> future = new CompletableFuture<>();
                try {
                    executor.execute(() -> {
                        try {
                            future.complete(blocking.fetch(playerName, playerUuid));
                        } catch (Exception e) {
                            future.complete(Optional.empty());
                        }
                    });
                } catch (RuntimeException e) {
                    future.complete(Optional.empty());
                    return future;
                }
                return future.orTimeout(Math.max(500, timeoutMs), TimeUnit.MILLISECONDS)
                        .exceptionally(throwable -> Optional.empty());
            }
        };
    }

    @Override
    public CompletableFuture<Component> renderFace(String playerName, String playerUuid) {
        return renderRows(playerName, playerUuid)
                .thenApply(rows -> FaceComposer.inline(rows, "\n", null));
    }

    @Override
    public CompletableFuture<List<Component>> renderRows(String playerName, String playerUuid) {
        SkinSettings current = settings;
        if (!current.enabled()) {
            return CompletableFuture.completedFuture(placeholderRows(current));
        }
        String key = cacheKey(playerName, playerUuid);
        CacheEntry cached = cache.get(key);
        if (cached != null && cached.expiresAt().isAfter(Instant.now())) {
            return CompletableFuture.completedFuture(cached.rows());
        }
        return inFlight.computeIfAbsent(key, ignored -> lookup(current, playerName, playerUuid, key));
    }

    @Override
    public Optional<Component> cachedFace(String playerName, String playerUuid) {
        CacheEntry entry = cache.get(cacheKey(playerName, playerUuid));
        if (entry == null || entry.expiresAt().isBefore(Instant.now()) || entry.placeholder()) {
            return Optional.empty();
        }
        return Optional.of(FaceComposer.inline(entry.rows(), "\n", null));
    }

    @Override
    public void invalidate(String playerUuid) {
        if (playerUuid == null) {
            return;
        }
        String normalized = playerUuid.toLowerCase(Locale.ROOT);
        cache.keySet().removeIf(key -> key.contains(normalized));
    }

    private CompletableFuture<List<Component>> lookup(SkinSettings current, String playerName, String playerUuid,
                                                      String key) {
        CompletableFuture<List<Component>> result = new CompletableFuture<>();
        Runnable task = () -> {
            boolean acquired = false;
            try {
                acquired = permits.tryAcquire(Math.max(1000, current.timeoutMs() * 2L), TimeUnit.MILLISECONDS);
                if (!acquired) {
                    // Busy with other skins: answer now, but do not cache, so the next announcement retries.
                    finish(key, result, placeholderRows(current));
                    return;
                }
                Optional<List<Component>> real = resolveRows(current, playerName, playerUuid);
                if (real.isPresent()) {
                    remember(key, real.get(), Duration.ofMinutes(current.cacheMinutes()), false);
                    finish(key, result, real.get());
                    return;
                }
                List<Component> placeholder = placeholderRows(current);
                remember(key, placeholder, Duration.ofMinutes(current.negativeCacheMinutes()), true);
                finish(key, result, placeholder);
                // Visible without debug: a face that cannot be resolved is the difference between a nice
                // announcement and a placeholder, so the operator should know which sources were tried.
                log.info("No skin could be resolved for " + playerName + " (uuid " + playerUuid + ") through "
                        + sources.stream().map(SkinSource::name).toList()
                        + "; the placeholder is shown and the lookup will be retried in the background.");
                scheduleRecovery(current, playerName, playerUuid, key);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                finish(key, result, placeholderRows(current));
            } catch (RuntimeException e) {
                log.debug("Skin rendering failed for {}: {}", playerName, e.getMessage());
                finish(key, result, placeholderRows(current));
            } finally {
                if (acquired) {
                    permits.release();
                }
            }
        };
        try {
            executor.execute(task);
        } catch (RuntimeException e) {
            // Pool already shutting down (plugin disable): answer instead of hanging the caller.
            finish(key, result, placeholderRows(current));
        }
        return result;
    }

    /**
     * Publishes the answer.
     *
     * <p>The in-flight entry is removed <em>before</em> the future completes: completing first would let a
     * caller that runs in the same millisecond find the finished lookup and receive the previous result
     * (typically the placeholder) instead of starting a fresh one.</p>
     */
    private void finish(String key, CompletableFuture<List<Component>> result, List<Component> rows) {
        inFlight.remove(key);
        result.complete(rows);
    }

    /** Tries every configured source and composes the rows of the first usable skin. */
    private Optional<List<Component>> resolveRows(SkinSettings current, String playerName, String playerUuid) {
        for (SkinSource source : sources) {
            try {
                Optional<SkinData> data = source.fetch(playerName, playerUuid)
                        .get(Math.max(1000, current.timeoutMs() * 2L), TimeUnit.MILLISECONDS);
                if (data.isEmpty() || !data.get().isValid()) {
                    continue;
                }
                List<Component> rows = FaceComposer.compose(data.get());
                if (rows.isEmpty()) {
                    continue;
                }
                log.debug("Skin for {} resolved through {}", playerName, source.name());
                return Optional.of(rows);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return Optional.empty();
            } catch (Exception e) {
                log.debug("Skin source {} failed for {}: {}", source.name(), playerName, e.getMessage());
            }
        }
        return Optional.empty();
    }

    /**
     * Retries a failed lookup a few times and upgrades the cached placeholder when the skin finally
     * arrives. Cheap: it reuses the worker pool and stops as soon as a real face is cached.
     */
    private void scheduleRecovery(SkinSettings current, String playerName, String playerUuid, String key) {
        if (!(executor instanceof ScheduledExecutorService scheduler)) {
            return;
        }
        for (int attempt = 1; attempt <= RECOVERY_ATTEMPTS; attempt++) {
            final long delay = RECOVERY_STEP_MS * attempt;
            final int round = attempt;
            try {
                scheduler.schedule(() -> {
                    CacheEntry entry = cache.get(key);
                    if (entry != null && !entry.placeholder()) {
                        return;
                    }
                    try {
                        executor.execute(() -> resolveRows(current, playerName, playerUuid).ifPresent(rows -> {
                            remember(key, rows, Duration.ofMinutes(current.cacheMinutes()), false);
                            log.debug("Skin for {} recovered on retry {}", playerName, round);
                        }));
                    } catch (RuntimeException ignored) {
                        // shutting down
                    }
                }, delay, TimeUnit.MILLISECONDS);
            } catch (RuntimeException e) {
                return;
            }
        }
    }

    private void remember(String key, List<Component> rows, Duration ttl, boolean placeholder) {
        if (cache.size() > MAX_ENTRIES) {
            Instant now = Instant.now();
            cache.entrySet().removeIf(entry -> entry.getValue().expiresAt().isBefore(now));
            if (cache.size() > MAX_ENTRIES) {
                cache.clear();
            }
        }
        cache.put(key, new CacheEntry(List.copyOf(rows), Instant.now().plus(ttl), placeholder));
    }

    /**
     * The configured placeholder.
     *
     * <p>Defaults to a single dim row of full blocks. Only characters that exist in Minecraft's font are
     * used here: a "missing glyph" square would look like a rendering bug, and a decorative character such
     * as {@code ▩} is exactly that.</p>
     */
    private List<Component> placeholderRows(SkinSettings current) {
        List<String> configured = current.fallbackRows();
        if (configured == null || configured.isEmpty()) {
            return List.of(miniMessage.deserialize("<dark_gray>" + SkinGlyphs.FULL_BLOCK.repeat(8) + "</dark_gray>"));
        }
        List<Component> rows = new ArrayList<>(configured.size());
        for (String row : configured) {
            rows.add(miniMessage.deserialize(row));
        }
        return List.copyOf(rows);
    }

    private static String cacheKey(String playerName, String playerUuid) {
        if (playerUuid != null && !playerUuid.isBlank()) {
            return playerUuid.toLowerCase(Locale.ROOT);
        }
        return playerName == null ? "unknown" : playerName.toLowerCase(Locale.ROOT);
    }

    private record CacheEntry(List<Component> rows, Instant expiresAt, boolean placeholder) {
    }
}
