package com.salkile.sdonations.reward;

import com.salkile.sdonations.api.extension.ExtensionRegistry;
import com.salkile.sdonations.api.extension.RewardType;
import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.config.RewardOperation;
import com.salkile.sdonations.config.RewardRule;
import com.salkile.sdonations.config.Settings;
import com.salkile.sdonations.platform.Players;
import com.salkile.sdonations.storage.OperationRecord;
import com.salkile.sdonations.storage.OperationState;
import com.salkile.sdonations.storage.Storage;
import com.salkile.sdonations.storage.StoredTransaction;
import com.salkile.sdonations.util.Placeholders;
import com.salkile.sdonations.util.SdLog;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Executes reward operations for a transaction.
 *
 * <p>Guarantees:</p>
 * <ul>
 *   <li>operations are persisted <em>before</em> they run, so a crash cannot silently drop a reward;</li>
 *   <li>an operation that already completed is never executed again — replays of the same webhook
 *       find the stored operations and skip them, which is what makes duplicate delivery impossible;</li>
 *   <li>a failure marks only that operation, never the already-completed ones;</li>
 *   <li>delayed rewards and offline players are deferred, not lost;</li>
 *   <li>text payloads come from configuration; webhook values are only substituted into them.</li>
 * </ul>
 */
public final class RewardEngine {

    private final Plugin plugin;
    private final Storage storage;
    private final Players players;
    private final RewardCommandRunner runner;
    private final ExtensionRegistry extensions;
    private final SdLog log;

    private final ExecutorService executor;
    private final ConcurrentLinkedQueue<OperationRecord> pending = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean draining = new AtomicBoolean();
    private final AtomicLong executedCount = new AtomicLong();
    private final AtomicLong failedCount = new AtomicLong();
    private final AtomicLong deferredCount = new AtomicLong();

    private volatile Settings settings;
    /** Presence check, overridable so the engine can also run outside a live server (tests, tooling). */
    private volatile java.util.function.Predicate<String> presence;

    public RewardEngine(Plugin plugin, Storage storage, Players players, RewardCommandRunner runner,
                        ExtensionRegistry extensions, SdLog log) {
        this.plugin = plugin;
        this.storage = storage;
        this.players = players;
        this.runner = runner;
        this.extensions = extensions;
        this.log = log;
        this.executor = Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "SDonations-Rewards");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void applySettings(Settings settings) {
        this.settings = settings;
    }

    /** Replaces the online-player check (used by tests and embedding scenarios). */
    public void setPresenceCheck(java.util.function.Predicate<String> presence) {
        this.presence = presence;
    }

    private boolean isOnline(String playerName) {
        java.util.function.Predicate<String> check = presence;
        if (check != null) {
            return check.test(playerName);
        }
        return players != null && players.online(playerName).isPresent();
    }

    /* -------------------------------------------------------------- delivery */

    /** Materializes and runs the reward rules of a freshly stored purchase. */
    public CompletableFuture<RewardReport> deliver(StoredTransaction stored, Settings snapshot) {
        Transaction transaction = stored.toTransaction();
        List<RewardRule> rules = RewardSelector.select(transaction, snapshot);
        if (rules.isEmpty()) {
            log.debug("No reward rule matched transaction {} ({})", stored.transactionId(), transaction.productNames());
            // Nothing to deliver. Discord/announcements are handled by the delivery layer, not here.
            return CompletableFuture.completedFuture(new RewardReport(0, 0, 0, "no matching reward rule"));
        }
        List<OperationRecord> operations = new ArrayList<>();
        Instant now = Instant.now();
        for (RewardRule rule : rules) {
            for (RewardOperation operation : rule.operations()) {
                String payload = Placeholders.apply(operation.payload(),
                        Placeholders.forTransaction(transaction, snapshot.serverName()));
                Instant available = now.plusSeconds(Math.max(0, operation.delaySeconds()));
                operations.add(new OperationRecord(0L, stored.id(), rule.id(), operation.id(),
                        "REWARD", operation.type(), payload, transaction.playerName(),
                        OperationState.PENDING, 0, null, now, available));
            }
        }
        if (operations.isEmpty()) {
            return CompletableFuture.completedFuture(new RewardReport(0, 0, 0, "rules matched but produced no commands"));
        }
        return storage.saveOperations(stored.id(), operations).thenCompose(saved -> {
            pending.addAll(saved);
            pump();
            return awaitCompletion(stored.id(), saved.size());
        });
    }

    /**
     * Waits for the operations of a transaction to settle. Polling is intentional: it keeps the
     * engine free of cross-thread locks and the delay is negligible compared with command execution.
     */
    private CompletableFuture<RewardReport> awaitCompletion(long transactionId, int expected) {
        CompletableFuture<RewardReport> future = new CompletableFuture<>();
        long deadline = System.currentTimeMillis() + 120_000L;
        poll(transactionId, future, deadline);
        return future;
    }

    /**
     * Re-checks the operation states of a transaction until they settle.
     *
     * <p>A dedicated delayed executor is used instead of the Bukkit scheduler so the engine also works
     * outside a running server (tests, tooling) and cannot be starved by a busy main thread.</p>
     */
    private void poll(long transactionId, CompletableFuture<RewardReport> future, long deadline) {
        storage.operationsFor(transactionId).whenComplete((operations, error) -> {
            if (error != null) {
                future.completeExceptionally(error);
                return;
            }
            long completed = operations.stream().filter(op -> op.state() == OperationState.COMPLETED).count();
            long failed = operations.stream()
                    .filter(op -> op.state() == OperationState.FAILED || op.state() == OperationState.AMBIGUOUS)
                    .count();
            long deferred = operations.stream()
                    .filter(op -> op.state() == OperationState.DEFERRED_OFFLINE).count();
            long open = operations.stream()
                    .filter(op -> op.state() == OperationState.PENDING
                            || op.state() == OperationState.RETRY_PENDING
                            || op.state() == OperationState.RUNNING)
                    .count();
            boolean timedOut = System.currentTimeMillis() > deadline;
            if (open > 0 && !timedOut) {
                CompletableFuture.delayedExecutor(200, TimeUnit.MILLISECONDS).execute(() ->
                        poll(transactionId, future, deadline));
                return;
            }
            String note = null;
            if (failed > 0) {
                note = failed + " reward operation(s) failed";
            } else if (deferred > 0) {
                note = deferred + " reward operation(s) deferred until the player is online";
            } else if (open > 0) {
                note = open + " reward operation(s) still pending";
            }
            future.complete(new RewardReport((int) completed, (int) failed, (int) open, note));
        });
    }

    /* ------------------------------------------------------------ execution */

    private void pump() {
        if (!draining.compareAndSet(false, true)) {
            return;
        }
        try {
            executor.execute(this::drain);
        } catch (RejectedExecutionException e) {
            draining.set(false);
        }
    }

    private void drain() {
        try {
            OperationRecord operation;
            while ((operation = pending.poll()) != null) {
                execute(operation);
            }
        } finally {
            draining.set(false);
            if (!pending.isEmpty()) {
                pump();
            }
        }
    }

    private void execute(OperationRecord operation) {
        try {
            executeSafely(operation);
        } catch (RuntimeException e) {
            // A failure here must never leave an operation stuck in RUNNING: it would be reported as
            // ambiguous on the next start even though nothing was dispatched.
            failedCount.incrementAndGet();
            log.error("Reward operation " + operation.operationId() + " could not be executed: "
                    + e.getMessage(), e);
            storage.updateOperation(operation.id(), OperationState.FAILED, operation.attempts(),
                    e.getClass().getSimpleName() + ": " + e.getMessage(), Instant.now());
        }
    }

    private void executeSafely(OperationRecord operation) {
        Settings snapshot = settings;
        if (snapshot == null) {
            return;
        }
        // Delayed operations whose deadline has not arrived go back to the queue through recovery.
        if (operation.availableAt() != null && operation.availableAt().isAfter(Instant.now())) {
            return;
        }
        Optional<StoredTransaction> parent = storage.findById(operation.transactionId()).join();
        if (parent.isEmpty()) {
            log.warn("Dropping orphan reward operation {} (transaction {} no longer exists)",
                    operation.operationId(), operation.transactionId());
            return;
        }
        Transaction transaction = parent.get().toTransaction();
        boolean online = isOnline(operation.playerName());
        boolean needsPlayer = "MESSAGE".equalsIgnoreCase(operation.type());
        if (!online && (needsPlayer || isOfflineSensitive(operation, snapshot))) {
            storage.updateOperation(operation.id(), OperationState.DEFERRED_OFFLINE, operation.attempts(),
                    "player offline", Instant.now());
            deferredCount.incrementAndGet();
            log.debug("Deferring reward {} for offline player {}", operation.operationId(), operation.playerName());
            return;
        }
        int attempt = operation.attempts() + 1;
        storage.updateOperation(operation.id(), OperationState.RUNNING, attempt, operation.lastError(), Instant.now());

        CompletableFuture<Void> execution = runOperation(operation, transaction, snapshot);
        execution.whenComplete((ignored, error) -> {
            if (error == null) {
                storage.updateOperation(operation.id(), OperationState.COMPLETED, attempt, null, Instant.now());
                executedCount.incrementAndGet();
                log.debug("Reward operation {} completed for transaction {}",
                        operation.operationId(), operation.transactionId());
                return;
            }
            failedCount.incrementAndGet();
            String message = rootMessage(error);
            if (snapshot.processing().retryPolicy().canRetry(attempt)) {
                Instant next = Instant.now().plus(snapshot.processing().retryPolicy().delayBefore(attempt + 1));
                storage.updateOperation(operation.id(), OperationState.RETRY_PENDING, attempt, message, next);
                log.warn("Reward operation {} failed (attempt {}), retrying at {}: {}",
                        operation.operationId(), attempt, next, message);
                // Self-healing retry: the operation is re-queued locally instead of waiting for the
                // periodic recovery pass, so a transient failure resolves within seconds.
                long delayMillis = Math.max(0, next.toEpochMilli() - System.currentTimeMillis());
                OperationRecord retry = new OperationRecord(operation.id(), operation.transactionId(),
                        operation.ruleId(), operation.operationId(), operation.kind(), operation.type(),
                        operation.payload(), operation.playerName(), OperationState.RETRY_PENDING, attempt,
                        message, Instant.now(), next);
                CompletableFuture.delayedExecutor(delayMillis, TimeUnit.MILLISECONDS)
                        .execute(() -> pending.add(retry));
                CompletableFuture.delayedExecutor(delayMillis + 50, TimeUnit.MILLISECONDS)
                        .execute(this::pump);
            } else {
                storage.updateOperation(operation.id(), OperationState.FAILED, attempt, message, Instant.now());
                log.error("Reward operation {} failed permanently after {} attempts: {}",
                        operation.operationId(), attempt, message);
            }
        });
    }

    /**
     * Rewards whose payload targets the player directly cannot run for an offline player. Payloads
     * that only mention the player inside a command the server can queue (e.g. LuckPerms) are still
     * executed, matching the configured {@code offline} policy.
     */
    private boolean isOfflineSensitive(OperationRecord operation, Settings snapshot) {
        if (!snapshot.allowOfflinePlayerRewards()) {
            return true;
        }
        for (RewardRule rule : snapshot.rewardRules()) {
            if (!rule.id().equals(operation.ruleId())) {
                continue;
            }
            for (RewardOperation config : rule.operations()) {
                if (config.id().equals(operation.operationId())) {
                    return config.queuesForOfflinePlayer() && "MESSAGE".equalsIgnoreCase(config.type());
                }
            }
        }
        return "MESSAGE".equalsIgnoreCase(operation.type());
    }

    private CompletableFuture<Void> runOperation(OperationRecord operation, Transaction transaction,
                                                 Settings snapshot) {
        String type = operation.type().toUpperCase(Locale.ROOT);
        return switch (type) {
            case "CONSOLE", "COMMAND" -> runner.runConsole(sanitize(operation.payload()));
            case "MESSAGE" -> runner.messagePlayer(operation.playerName(), operation.payload())
                    .thenAccept(sent -> {
                        if (!sent) {
                            throw new IllegalStateException("player is not online");
                        }
                    });
            default -> {
                Optional<RewardType> rewardType = extensions.rewardType(type);
                if (rewardType.isEmpty()) {
                    throw new IllegalStateException("unknown reward type '" + type + "'");
                }
                CompletableFuture<Void> future = new CompletableFuture<>();
                executor.execute(() -> {
                    try {
                        rewardType.get().execute(new RewardType.RewardContext() {
                            @Override
                            public Transaction transaction() {
                                return transaction;
                            }

                            @Override
                            public String payload() {
                                return operation.payload();
                            }

                            @Override
                            public String playerName() {
                                return operation.playerName();
                            }

                            @Override
                            public String playerUuid() {
                                return transaction.playerUuid();
                            }
                        });
                        future.complete(null);
                    } catch (Throwable t) {
                        future.completeExceptionally(t);
                    }
                });
                yield future;
            }
        };
    }

    /** Strips a leading slash and removes line breaks so a payload cannot smuggle a second command. */
    static String sanitize(String payload) {
        return Sanitizer.sanitize(payload);
    }

    /* -------------------------------------------------------------- recovery */

    /** Re-queues everything that is due: startup recovery and the periodic recovery task. */
    public CompletableFuture<Integer> recoverQueue() {
        return storage.dueOperations(Instant.now(), 500).thenCompose(operations -> {
            if (!operations.isEmpty()) {
                pending.addAll(operations);
                pump();
                log.info("Recovered {} pending reward operation(s)", operations.size());
            }
            return CompletableFuture.completedFuture(operations.size());
        });
    }

    public CompletableFuture<Integer> resumeOperations(long transactionId) {
        return storage.operationsFor(transactionId).thenCompose(operations -> {
            List<OperationRecord> open = operations.stream()
                    .filter(op -> op.state() == OperationState.PENDING
                            || op.state() == OperationState.RETRY_PENDING
                            || op.state() == OperationState.DEFERRED_OFFLINE)
                    .toList();
            pending.addAll(open);
            pump();
            return CompletableFuture.completedFuture(open.size());
        });
    }

    /** Delivers operations deferred for an offline player when they join. */
    public CompletableFuture<Integer> resumeForPlayer(String playerName, String playerUuid) {
        return storage.operationsForPlayer(playerName, playerUuid).thenCompose(operations -> {
            if (operations.isEmpty()) {
                return CompletableFuture.completedFuture(0);
            }
            List<CompletableFuture<Void>> updates = new ArrayList<>();
            for (OperationRecord operation : operations) {
                updates.add(storage.updateOperation(operation.id(), OperationState.PENDING,
                        operation.attempts(), operation.lastError(), Instant.now()));
            }
            return CompletableFuture.allOf(updates.toArray(CompletableFuture[]::new)).thenCompose(v -> {
                pending.addAll(operations);
                pump();
                log.info("Delivering {} queued reward(s) to {}", operations.size(), playerName);
                return CompletableFuture.completedFuture(operations.size());
            });
        });
    }

    public void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
        pending.clear();
    }

    public long executed() {
        return executedCount.get();
    }

    public long failed() {
        return failedCount.get();
    }

    public long deferred() {
        return deferredCount.get();
    }

    public int pendingCount() {
        return pending.size();
    }

    private static String rootMessage(Throwable throwable) {
        Throwable current = throwable;
        while (current.getCause() != null && current.getCause() != current) {
            current = current.getCause();
        }
        return current.getMessage() == null ? current.getClass().getSimpleName() : current.getMessage();
    }

    /**
     * Outcome of running a transaction's rewards.
     *
     * @param succeeded number of operations that completed
     * @param failed    number that failed permanently
     * @param pending   number still open (retry/deferred)
     * @param note      human readable summary, may be {@code null}
     */
    public record RewardReport(int succeeded, int failed, int pending, String note) {
    }

    /** Snapshot helper used by commands. */
    public Map<String, Object> statistics() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("executed", executedCount.get());
        map.put("failed", failedCount.get());
        map.put("deferred", deferredCount.get());
        map.put("pending", pending.size());
        return map;
    }
}
