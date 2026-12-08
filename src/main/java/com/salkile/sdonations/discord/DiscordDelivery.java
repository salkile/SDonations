package com.salkile.sdonations.discord;

import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.config.DiscordSettings;
import com.salkile.sdonations.config.Settings;
import com.salkile.sdonations.storage.OperationState;
import com.salkile.sdonations.storage.Storage;
import com.salkile.sdonations.util.Placeholders;
import com.salkile.sdonations.util.SdLog;
import com.salkile.sdonations.util.Text;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.salkile.sdonations.util.Json;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Discord webhook delivery.
 *
 * <p>This subsystem is fully independent from Minecraft announcements:</p>
 * <ul>
 *   <li>it reads only the normalized transaction, never the announcement filters;</li>
 *   <li>it never changes the transaction status — a failure is recorded in the delivery table and
 *       retried, so a Discord outage can neither fail a purchase nor duplicate a reward;</li>
 *   <li>requests are bounded by a queue limit and a worker count, and honour Discord's
 *       {@code 429} + {@code retry_after} rate limiting with exponential backoff;</li>
 *   <li>the webhook URL is never logged.</li>
 * </ul>
 */
public final class DiscordDelivery {

    private static final String CHANNEL = "discord";

    private final Storage storage;
    private final HttpClient client;
    private final SdLog log;
    private final ExecutorService workers;
    private final ConcurrentLinkedQueue<Job> queue = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean draining = new AtomicBoolean();
    private final AtomicLong delivered = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();

    private volatile Settings settings;

    public DiscordDelivery(Storage storage, HttpClient client, SdLog log) {
        this.storage = storage;
        this.client = client;
        this.log = log;
        this.workers = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "SDonations-Discord");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void applySettings(Settings settings) {
        this.settings = settings;
    }

    /** Queues a purchase announcement. Returns immediately; delivery happens on the worker pool. */
    public void enqueue(Transaction transaction) {
        Settings snapshot = settings;
        if (snapshot == null || transaction == null) {
            return;
        }
        DiscordSettings discord = snapshot.discord();
        if (!discord.isUsable()) {
            return;
        }
        if (queue.size() >= discord.queueCapacity()) {
            dropped.incrementAndGet();
            log.warn("Discord queue is full ({} items): announcement for transaction {} was dropped "
                    + "(the purchase itself is unaffected)", discord.queueCapacity(), transaction.id());
            return;
        }
        queue.add(new Job(transaction, snapshot, 1));
        storage.upsertDelivery(transaction.id(), CHANNEL, OperationState.PENDING, 0, null);
        pump();
    }

    /** Re-queues deliveries that were left pending by a shutdown or a Discord outage. */
    public CompletableFuture<Integer> recover() {
        return storage.pendingDeliveries(CHANNEL, 100).thenCompose(deliveries -> {
            if (deliveries.isEmpty()) {
                return CompletableFuture.completedFuture(0);
            }
            for (var delivery : deliveries) {
                storage.findById(delivery.transactionId()).thenAccept(optional -> optional.ifPresent(stored -> {
                    Settings snapshot = settings;
                    if (snapshot != null && snapshot.discord().isUsable()
                            && stored.toTransaction().status().isPurchaseLike()) {
                        queue.add(new Job(stored.toTransaction(), snapshot, Math.max(1, delivery.attempts())));
                    }
                }));
            }
            pump();
            return CompletableFuture.completedFuture(deliveries.size());
        });
    }

    private void pump() {
        if (!draining.compareAndSet(false, true)) {
            return;
        }
        try {
            workers.execute(this::drain);
        } catch (RejectedExecutionException e) {
            draining.set(false);
        }
    }

    private void drain() {
        try {
            Job job;
            while ((job = queue.poll()) != null) {
                deliver(job);
            }
        } finally {
            draining.set(false);
            if (!queue.isEmpty()) {
                pump();
            }
        }
    }

    private void deliver(Job job) {
        DiscordSettings discord = job.settings().discord();
        JsonObject payload = buildPayload(job.transaction(), job.settings());
        HttpRequest request = HttpRequest.newBuilder(URI.create(discord.webhookUrl()))
                .timeout(Duration.ofMillis(discord.timeoutMs()))
                .header("Content-Type", "application/json")
                .header("User-Agent", "SDonations/1.0.1")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString(), StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                delivered.incrementAndGet();
                storage.upsertDelivery(job.transaction().id(), CHANNEL, OperationState.COMPLETED,
                        job.attempt(), null);
                log.debug("Discord announcement delivered for transaction {}", job.transaction().id());
                return;
            }
            if (status == 429) {
                long retryAfter = retryAfterMillis(response);
                log.debug("Discord rate limit reached, retrying in {}ms", retryAfter);
                requeue(job, retryAfter, "rate limited");
                return;
            }
            if (status == 404 || status == 401 || status == 403) {
                failed.incrementAndGet();
                String reason = "webhook rejected (HTTP " + status + ")";
                storage.upsertDelivery(job.transaction().id(), CHANNEL, OperationState.FAILED,
                        job.attempt(), reason);
                log.warn("Discord webhook is not usable ({}). Fix discord.yml; the purchase was still "
                        + "processed normally.", status);
                return;
            }
            long backoff = backoffMillis(job.attempt());
            log.debug("Discord delivery failed with HTTP {}, retrying in {}ms", status, backoff);
            requeue(job, backoff, "HTTP " + status);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            requeue(job, backoffMillis(job.attempt()), "interrupted");
        } catch (Exception e) {
            long backoff = backoffMillis(job.attempt());
            log.debug("Discord delivery error ({}), retrying in {}ms", e.getMessage(), backoff);
            requeue(job, backoff, e.getClass().getSimpleName());
        }
    }

    private void requeue(Job job, long delayMillis, String reason) {
        DiscordSettings discord = job.settings().discord();
        if (job.attempt() >= discord.maxAttempts()) {
            failed.incrementAndGet();
            storage.upsertDelivery(job.transaction().id(), CHANNEL, OperationState.FAILED, job.attempt(), reason);
            log.warn("Discord announcement for transaction {} failed after {} attempts ({}). "
                    + "The purchase was still processed normally.", job.transaction().id(), job.attempt(), reason);
            return;
        }
        storage.upsertDelivery(job.transaction().id(), CHANNEL, OperationState.RETRY_PENDING,
                job.attempt(), reason);
        Job retry = new Job(job.transaction(), job.settings(), job.attempt() + 1);
        try {
            CompletableFuture.delayedExecutor(delayMillis, TimeUnit.MILLISECONDS).execute(() -> {
                queue.add(retry);
                pump();
            });
        } catch (RejectedExecutionException e) {
            dropped.incrementAndGet();
        }
    }

    private static long backoffMillis(int attempt) {
        long base = Math.min(60_000L, 1000L * (1L << Math.min(6, attempt - 1)));
        return base + ThreadLocalRandom.current().nextLong(250);
    }

    private static long retryAfterMillis(HttpResponse<String> response) {
        try {
            return Json.parseObject(response.body())
                    .flatMap(object -> Json.decimal(object, "retry_after"))
                    .map(value -> (long) (value.doubleValue() * 1000))
                    .orElse(1500L);
        } catch (RuntimeException e) {
            return 1500L;
        }
    }

    /* --------------------------------------------------------------- payload */

    JsonObject buildPayload(Transaction transaction, Settings snapshot) {
        DiscordSettings discord = snapshot.discord();
        var placeholders = Placeholders.forTransaction(transaction, snapshot.serverName());
        placeholders.remove("head");

        String title = Text.truncate(Text.stripTags(Placeholders.apply(discord.titleTemplate(), placeholders)), 256);
        String description = Text.truncate(Text.stripTags(Placeholders.apply(discord.descriptionTemplate(), placeholders)), 4000);
        String footer = Text.truncate(Text.stripTags(Placeholders.apply(discord.footerTemplate(), placeholders)), 2048);

        JsonObject embed = new JsonObject();
        embed.addProperty("title", title.isEmpty() ? "New purchase" : title);
        embed.addProperty("description", description.isEmpty() ? "A purchase was completed." : description);
        embed.addProperty("color", parseColor(discord.color()));
        embed.addProperty("timestamp", (transaction.createdAt() == null ? Instant.now() : transaction.createdAt()).toString());

        JsonObject footerObject = new JsonObject();
        footerObject.addProperty("text", footer.isEmpty() ? snapshot.serverName() : footer);
        embed.add("footer", footerObject);

        JsonArray fields = new JsonArray();
        fields.add(field("Product", transaction.productNames(), true));
        fields.add(field("Amount", transaction.amount() == null ? "-"
                : transaction.amount().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()
                + " " + (transaction.currency() == null ? "" : transaction.currency()), true));
        fields.add(field("Provider", Placeholders.providerDisplayName(transaction.provider()), true));
        if (!transaction.primaryProductId().isEmpty()) {
            fields.add(field("Product ID", transaction.primaryProductId(), true));
        }
        if (!transaction.playerName().isEmpty()) {
            fields.add(field("Player", transaction.playerName(), true));
        }
        fields.add(field("Transaction", transaction.transactionId(), false));
        embed.add("fields", fields);

        if (discord.includePlayerHead() && transaction.playerUuid() != null) {
            JsonObject thumbnail = new JsonObject();
            thumbnail.addProperty("url", "https://mc-heads.net/avatar/"
                    + transaction.playerUuid().replace("-", "") + "/128");
            embed.add("thumbnail", thumbnail);
        }

        JsonObject json = new JsonObject();
        if (discord.username() != null && !discord.username().isBlank()) {
            json.addProperty("username", discord.username());
        }
        if (discord.avatarUrl() != null && !discord.avatarUrl().isBlank()) {
            json.addProperty("avatar_url", discord.avatarUrl());
        }
        if (discord.storeUrl() != null && !discord.storeUrl().isBlank()) {
            json.addProperty("content", (discord.mentionEveryone() ? "@here " : "")
                    + "**" + discord.storeLabel() + "**: " + discord.storeUrl());
        } else if (discord.mentionEveryone()) {
            json.addProperty("content", "@here");
        }
        JsonArray embeds = new JsonArray();
        embeds.add(embed);
        json.add("embeds", embeds);
        // Never allow the configured templates to ping roles/users unexpectedly.
        JsonObject allowedMentions = new JsonObject();
        allowedMentions.add("parse", new JsonArray());
        json.add("allowed_mentions", allowedMentions);
        return json;
    }

    private static JsonObject field(String name, String value, boolean inline) {
        JsonObject field = new JsonObject();
        field.addProperty("name", Text.truncate(name, 256));
        field.addProperty("value", Text.truncate(value == null || value.isBlank() ? "-" : value, 1024));
        field.addProperty("inline", inline);
        return field;
    }

    private static int parseColor(String value) {
        try {
            String hex = value == null ? "" : value.trim().replace("#", "");
            return (int) Long.parseLong(hex, 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return 0x2ECC71;
        }
    }

    public long delivered() {
        return delivered.get();
    }

    public long failedCount() {
        return failed.get();
    }

    public long droppedCount() {
        return dropped.get();
    }

    public int queueSize() {
        return queue.size();
    }

    public boolean isUsable() {
        Settings snapshot = settings;
        return snapshot != null && snapshot.discord().isUsable();
    }

    public void shutdown() {
        workers.shutdown();
        try {
            if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
                workers.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            workers.shutdownNow();
        }
        queue.clear();
    }

    private record Job(Transaction transaction, Settings settings, int attempt) {
    }

    /** Exposed for the test command so the payload can be validated without a live webhook. */
    public List<String> validate() {
        Settings snapshot = settings;
        if (snapshot == null || !snapshot.discord().enabled()) {
            return List.of("discord disabled");
        }
        if (!snapshot.discord().isUsable()) {
            return List.of("webhook URL missing or invalid");
        }
        return List.of();
    }
}
