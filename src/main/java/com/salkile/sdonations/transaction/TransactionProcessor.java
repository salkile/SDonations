package com.salkile.sdonations.transaction;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.PurchaseEvent;
import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.model.TransactionStatus;
import com.salkile.sdonations.api.event.TransactionEvent;
import com.salkile.sdonations.config.Settings;
import com.salkile.sdonations.platform.Players;
import com.salkile.sdonations.reward.RewardEngine;
import com.salkile.sdonations.reward.RevocationEngine;
import com.salkile.sdonations.storage.OperationRecord;
import com.salkile.sdonations.storage.OperationState;
import com.salkile.sdonations.storage.Storage;
import com.salkile.sdonations.storage.StoredTransaction;
import com.salkile.sdonations.util.Json;
import com.salkile.sdonations.util.SdLog;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Accepts normalized events and drives them through the transaction state machine.
 *
 * <p>Pipeline:</p>
 * <pre>
 * webhook -> validate -> deduplicate (provider + transaction id) -> persist (RECEIVED)
 *         -> resolve player -> select reward rules -> persist operations (QUEUED)
 *         -> reward engine executes operations -> COMPLETED / PARTIAL / FAILED
 *         -> announcements + Discord (independent, never able to downgrade the transaction)
 * </pre>
 *
 * <p>Reversal events (refund / chargeback / subscription end) follow a separate path: if the original
 * purchase exists, its reward operations are reverted; if it does not, the reversal is stored and
 * applied when the purchase eventually arrives.</p>
 */
public final class TransactionProcessor {

    private final Plugin plugin;
    private final Storage storage;
    private final Players players;
    private final RewardEngine rewards;
    private final RevocationEngine revocations;
    private final SdLog log;

    private final ExecutorService workerPool;
    private final ConcurrentLinkedQueue<Supplier<CompletableFuture<?>>> queue =
            new ConcurrentLinkedQueue<>();
    private final AtomicLong queuedCount = new AtomicLong();
    private final AtomicLong processedCount = new AtomicLong();
    private final AtomicLong rejectedCount = new AtomicLong();
    private final AtomicBoolean draining = new AtomicBoolean();
    private final Object queueMonitor = new Object();

    private volatile Settings settings;
    private volatile boolean running = true;

    public TransactionProcessor(Plugin plugin, Storage storage, Players players, RewardEngine rewards,
                                RevocationEngine revocations, SdLog log) {
        this.plugin = plugin;
        this.storage = storage;
        this.players = players;
        this.rewards = rewards;
        this.revocations = revocations;
        this.log = log;
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "SDonations-Processing");
            thread.setDaemon(true);
            return thread;
        };
        this.workerPool = Executors.newCachedThreadPool(factory);
    }

    public void applySettings(Settings settings) {
        this.settings = settings;
    }

    public Settings settings() {
        return settings;
    }

    /* ------------------------------------------------------------------ intake */

    /**
     * Accepts a normalized event.
     *
     * @return the stored transaction, empty when the event was a duplicate or could not be validated
     */
    public CompletableFuture<Optional<Transaction>> accept(PurchaseEvent event) {
        Settings snapshot = settings;
        CompletableFuture<Optional<Transaction>> result = new CompletableFuture<>();
        if (event == null) {
            result.complete(Optional.empty());
            return result;
        }
        String validationError = validate(event, snapshot);
        if (validationError != null) {
            rejectedCount.incrementAndGet();
            log.warn("Rejected {} event {}: {}", event.provider(), event.transactionId(), validationError);
            result.complete(Optional.empty());
            return result;
        }
        // Reserve a queue slot before touching the database: an unbounded backlog must never happen.
        if (queuedCount.get() >= snapshot.processing().queueCapacity()) {
            rejectedCount.incrementAndGet();
            log.warn("Processing queue is full ({} items): {} event {} was not accepted",
                    snapshot.processing().queueCapacity(), event.provider(), event.transactionId());
            result.complete(Optional.empty());
            return result;
        }
        queuedCount.incrementAndGet();
        enqueue(() -> processEvent(event, snapshot)
                .handle((value, error) -> {
                    queuedCount.decrementAndGet();
                    if (error != null) {
                        result.completeExceptionally(error);
                    } else {
                        result.complete(value);
                    }
                    return null;
                }));
        return result;
    }

    private String validate(PurchaseEvent event, Settings snapshot) {
        if (event.provider() == null || event.provider().isBlank()) {
            return "missing provider";
        }
        if (event.transactionId() == null || event.transactionId().isBlank()) {
            return "missing transaction id";
        }
        if (event.transactionId().length() > 160) {
            return "transaction id too long";
        }
        if (event.kind() == null) {
            return "missing event kind";
        }
        boolean needsPlayer = event.grantsRewards();
        if (needsPlayer) {
            if (event.playerName() == null || event.playerName().isBlank()) {
                return "missing player name";
            }
            if (!event.playerName().matches("[A-Za-z0-9_.\\-]{1,32}")) {
                return "player name contains invalid characters";
            }
            if (event.products().isEmpty()) {
                return "no products";
            }
            if (event.amount() != null && event.amount().signum() < 0) {
                return "negative amount";
            }
            if (event.currency() == null || event.currency().isBlank()) {
                return "missing currency";
            }
            if (!snapshot.isProviderEnabled(event.provider())
                    && !"manual".equalsIgnoreCase(event.provider())) {
                return "provider '" + event.provider() + "' is disabled";
            }
        }
        for (Product product : event.products()) {
            if (product.id() == null || product.id().isBlank()) {
                return "product without id";
            }
            if (product.id().length() > 120) {
                return "product id too long";
            }
        }
        return null;
    }

    /* ------------------------------------------------------------------ workers */

    private void enqueue(Supplier<CompletableFuture<?>> task) {
        queue.add(task);
        if (draining.compareAndSet(false, true)) {
            workerPool.execute(this::drain);
        }
        synchronized (queueMonitor) {
            queueMonitor.notifyAll();
        }
    }

    private void drain() {
        try {
            while (running) {
                Supplier<CompletableFuture<?>> task = queue.poll();
                if (task == null) {
                    synchronized (queueMonitor) {
                        if (queue.isEmpty()) {
                            break;
                        }
                    }
                    continue;
                }
                try {
                    task.get().join();
                } catch (RuntimeException e) {
                    log.error("Processing task failed: " + e.getMessage(), e);
                }
            }
        } finally {
            draining.set(false);
            if (!queue.isEmpty() && running && draining.compareAndSet(false, true)) {
                workerPool.execute(this::drain);
            }
        }
    }

    private CompletableFuture<Optional<Transaction>> processEvent(PurchaseEvent event, Settings snapshot) {
        CompletableFuture<Optional<Transaction>> outcome = new CompletableFuture<>();
        storage.recordWebhookEvent(event.provider(), event.eventId(), event.kind().name(), "received")
                .thenCompose(ignored -> players.resolve(event.playerName(), event.playerUuid()))
                .thenCompose(uuid -> persist(event, uuid.map(java.util.UUID::toString).orElse(null), snapshot))
                .whenComplete((stored, error) -> {
                    if (error != null) {
                        log.error("Could not persist " + event.provider() + " event " + event.transactionId()
                                + ": " + error.getMessage(), error);
                        outcome.completeExceptionally(error);
                        return;
                    }
                    if (stored.isEmpty()) {
                        outcome.complete(Optional.empty());
                        return;
                    }
                    route(stored.get(), snapshot).whenComplete((ignored, routeError) -> {
                        if (routeError != null) {
                            log.error("Routing failed for transaction " + stored.get().id() + ": "
                                    + routeError.getMessage(), routeError);
                            outcome.completeExceptionally(routeError);
                        } else {
                            processedCount.incrementAndGet();
                            outcome.complete(Optional.of(stored.get().toTransaction()));
                        }
                    });
                });
        return outcome;
    }

    /**
     * Stores the event with deduplication, and folds it into an existing row when the same
     * provider transaction is seen again (a refund for an already known purchase, for instance).
     */
    private CompletableFuture<Optional<StoredTransaction>> persist(PurchaseEvent event, String playerUuid,
                                                                   Settings snapshot) {
        Instant now = Instant.now();
        TransactionStatus initial = event.grantsRewards() ? TransactionStatus.RECEIVED : TransactionStatus.AWAITING_PURCHASE;
        if (event.kind() == TransactionKind.ORDER_CANCELLED || event.kind() == TransactionKind.PAYMENT_DECLINED) {
            initial = TransactionStatus.CANCELLED;
        }
        StoredTransaction candidate = new StoredTransaction(0L, event.provider(), event.transactionId(),
                event.kind(), initial, event.playerName(), playerUuid, event.amount(), event.currency(),
                event.products(), event.occurredAt(), now, event.eventId(), null, event.subscriptionReference());

        if (event.revokesRewards()) {
            return handleReversal(event, candidate, snapshot);
        }
        return storage.insertIfAbsent(candidate).thenApply(result -> {
            if (result.inserted()) {
                fire(new TransactionEvent.Received(result.transaction().toTransaction()));
                log.info("Accepted {} {} from {} for {} ({})", event.provider(), event.kind(),
                        event.playerName(), formatAmount(event.amount(), event.currency()), event.transactionId());
                return Optional.of(result.transaction());
            }
            log.info("Duplicate {} event for transaction {} ignored (already stored as {})",
                    event.provider(), event.transactionId(), result.transaction().status());
            return Optional.empty();
        });
    }

    private CompletableFuture<Optional<StoredTransaction>> handleReversal(PurchaseEvent event,
                                                                         StoredTransaction candidate,
                                                                         Settings snapshot) {
        return storage.recordReversal(event.provider(), event.transactionId(), event.kind().name(),
                        event.rawSummary(), event.occurredAt())
                .thenCompose(ignored -> storage.findByKey(event.provider(), event.transactionId()))
                .thenCompose(existing -> {
                    if (existing.isEmpty()) {
                        log.warn("{} {} for unknown transaction {}: stored as pending reversal "
                                        + "(it will be applied when the purchase arrives)",
                                event.provider(), event.kind(), event.transactionId());
                        return storage.insertIfAbsent(candidate).thenApply(result -> {
                            fire(new TransactionEvent.Received(result.transaction().toTransaction()));
                            return Optional.of(result.transaction());
                        });
                    }
                    StoredTransaction purchase = existing.get();
                    return storage.findPendingReversal(event.provider(), event.transactionId())
                            .thenCompose(reversal -> {
                                CompletableFuture<Void> markApplied = reversal
                                        .map(record -> storage.markReversalApplied(record.id()))
                                        .orElse(CompletableFuture.completedFuture(null));
                                return markApplied.thenCompose(v -> applyReversal(purchase, event, snapshot));
                            })
                            .thenApply(v -> Optional.<StoredTransaction>empty());
                });
    }

    private CompletableFuture<Void> applyReversal(StoredTransaction purchase, PurchaseEvent event, Settings snapshot) {
        TransactionStatus target = switch (event.kind()) {
            case REFUND -> TransactionStatus.REFUNDED;
            case CHARGEBACK -> TransactionStatus.REFUNDED;
            case SUBSCRIPTION_ENDED -> TransactionStatus.REVOKED;
            case SUBSCRIPTION_CANCELLATION_REQUESTED -> purchase.status();
            default -> purchase.status();
        };
        String note = event.kind().name() + (event.rawSummary() == null ? "" : ": " + event.rawSummary());
        return revocations.reverse(purchase.toTransaction(), event.kind(), snapshot)
                .thenCompose(result -> {
                    TransactionStatus finalStatus = result.revoked() || event.kind() == TransactionKind.SUBSCRIPTION_ENDED
                            ? target : (event.kind() == TransactionKind.SUBSCRIPTION_CANCELLATION_REQUESTED
                            ? purchase.status() : target);
                    return storage.updateStatusAndNote(purchase.id(), finalStatus.name(), note);
                })
                .thenApply(v -> {
                    Transaction updated = new Transaction(purchase.id(), purchase.provider(),
                            purchase.transactionId(), purchase.kind(), target, purchase.playerName(),
                            purchase.playerUuid(), purchase.amount(), purchase.currency(), purchase.products(),
                            purchase.createdAt(), Instant.now(), purchase.eventId(), note);
                    fire(new TransactionEvent.Reversed(updated));
                    log.info("{} {} applied to transaction {}", event.provider(), event.kind(), purchase.transactionId());
                    return null;
                });
    }

    /* ------------------------------------------------------------------ routing */

    private CompletableFuture<Void> route(StoredTransaction stored, Settings snapshot) {
        Transaction transaction = stored.toTransaction();
        return switch (stored.kind()) {
            case PURCHASE, SUBSCRIPTION_STARTED, SUBSCRIPTION_RENEWED ->
                    rewards.deliver(stored, snapshot).thenCompose(report -> finish(stored, report, snapshot));
            case SUBSCRIPTION_CANCELLATION_REQUESTED, SUBSCRIPTION_CANCELLATION_ABORTED ->
                    handleCancellationNotice(stored, snapshot);
            case ORDER_CANCELLED, PAYMENT_DECLINED -> CompletableFuture.completedFuture(null);
            default -> {
                log.debug("No action for transaction kind {}", stored.kind());
                yield CompletableFuture.completedFuture(null);
            }
        };
    }

    private CompletableFuture<Void> handleCancellationNotice(StoredTransaction stored, Settings snapshot) {
        // A cancellation request does not remove what was already paid for. Only inform the player
        // and staff; the actual revocation happens on recurring-payment.ended.
        String note = stored.kind() == TransactionKind.SUBSCRIPTION_CANCELLATION_REQUESTED
                ? "Subscription cancellation requested; rewards stay until the paid period ends"
                : "Subscription cancellation aborted; the subscription renews normally";
        return storage.updateStatusAndNote(stored.id(), TransactionStatus.COMPLETED.name(), note)
                .thenApply(v -> {
                    log.info("{}: {}", stored.transactionId(), note);
                    return null;
                });
    }

    private CompletableFuture<Void> finish(StoredTransaction stored, RewardEngine.RewardReport report,
                                           Settings snapshot) {
        TransactionStatus status;
        String note = report.note();
        if (report.failed() == 0 && report.pending() == 0) {
            status = TransactionStatus.COMPLETED;
        } else if (report.succeeded() > 0) {
            status = report.pending() > 0 ? TransactionStatus.RETRY_PENDING : TransactionStatus.PARTIAL;
        } else if (report.pending() > 0) {
            status = TransactionStatus.RETRY_PENDING;
        } else {
            status = TransactionStatus.FAILED;
        }
        // A completed purchase is never downgraded by a later announcement/Discord problem; those are
        // recorded separately, so nothing else can touch this status afterwards.
        return storage.updateStatusAndNote(stored.id(), status.name(), note)
                .thenApply(v -> {
                    Transaction transaction = new Transaction(stored.id(), stored.provider(),
                            stored.transactionId(), stored.kind(), status, stored.playerName(), stored.playerUuid(),
                            stored.amount(), stored.currency(), stored.products(), stored.createdAt(),
                            Instant.now(), stored.eventId(), note);
                    if (status == TransactionStatus.COMPLETED) {
                        fire(new TransactionEvent.Completed(transaction));
                    } else if (status == TransactionStatus.PARTIAL || status == TransactionStatus.FAILED) {
                        fire(new TransactionEvent.Failed(transaction, note));
                        log.warn("Transaction {} finished as {}: {}", stored.transactionId(), status, note);
                    }
                    return null;
                });
    }

    /* ----------------------------------------------------------- public helpers */

    /** Re-queues every operation that failed or was interrupted. Used by {@code /sd retry}. */
    public CompletableFuture<Integer> retry(long transactionId) {
        return storage.operationsFor(transactionId).thenCompose(operations -> {
            List<OperationRecord> retryable = operations.stream()
                    .filter(op -> op.state() == OperationState.FAILED
                            || op.state() == OperationState.RETRY_PENDING
                            || op.state() == OperationState.AMBIGUOUS
                            || op.state() == OperationState.DEFERRED_OFFLINE)
                    .toList();
            if (retryable.isEmpty()) {
                return CompletableFuture.completedFuture(0);
            }
            CompletableFuture<?>[] updates = retryable.stream()
                    .map(op -> storage.updateOperation(op.id(), OperationState.PENDING, 0, null, Instant.now()))
                    .toArray(CompletableFuture[]::new);
            return CompletableFuture.allOf(updates).thenCompose(v ->
                    rewards.resumeOperations(transactionId).thenApply(resumed -> retryable.size()));
        });
    }

    /** Called at startup: resumes everything that was pending when the server stopped. */
    public CompletableFuture<Integer> recover() {
        return storage.operationsInState(List.of(OperationState.PENDING, OperationState.RETRY_PENDING,
                        OperationState.DEFERRED_OFFLINE, OperationState.RUNNING), 5000)
                .thenCompose(operations -> {
                    if (operations.isEmpty()) {
                        return CompletableFuture.completedFuture(0);
                    }
                    List<CompletableFuture<Void>> updates = new ArrayList<>();
                    for (OperationRecord operation : operations) {
                        if (operation.state() == OperationState.RUNNING) {
                            // Interrupted mid-flight: the command may or may not have run. Running it
                            // again could duplicate a reward, so an administrator has to decide.
                            log.warn("Reward operation {} of transaction {} was interrupted; "
                                            + "marked AMBIGUOUS for review (/sd transaction {})",
                                    operation.operationId(), operation.transactionId(), operation.transactionId());
                            updates.add(storage.updateOperation(operation.id(), OperationState.AMBIGUOUS,
                                    operation.attempts(), "interrupted during execution", Instant.now()));
                        } else {
                            updates.add(storage.updateOperation(operation.id(), OperationState.PENDING,
                                    operation.attempts(), operation.lastError(), Instant.now()));
                        }
                    }
                    return CompletableFuture.allOf(updates.toArray(CompletableFuture[]::new))
                            .thenCompose(v -> rewards.recoverQueue())
                            .thenApply(queued -> operations.size());
                });
    }

    public CompletableFuture<Integer> resumePending() {
        return rewards.recoverQueue();
    }

    public void shutdown() {
        running = false;
        synchronized (queueMonitor) {
            queueMonitor.notifyAll();
        }
        workerPool.shutdown();
        try {
            if (!workerPool.awaitTermination(15, TimeUnit.SECONDS)) {
                workerPool.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            workerPool.shutdownNow();
        }
        queue.clear();
    }

    public long queued() {
        return queuedCount.get();
    }

    public long processed() {
        return processedCount.get();
    }

    public long rejected() {
        return rejectedCount.get();
    }

    private <T extends org.bukkit.event.Event> void fire(T event) {
        try {
            if (Bukkit.isPrimaryThread()) {
                Bukkit.getPluginManager().callEvent(event);
            } else {
                Bukkit.getScheduler().runTask(plugin, () -> Bukkit.getPluginManager().callEvent(event));
            }
        } catch (RejectedExecutionException | IllegalStateException e) {
            log.debug("Could not fire {}: {}", event.getClass().getSimpleName(), e.getMessage());
        }
    }

    /** Formats an amount for logs and chat. */
    public static String formatAmount(BigDecimal amount, String currency) {
        if (amount == null) {
            return "0 " + (currency == null ? "" : currency);
        }
        return amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString()
                + " " + (currency == null ? "" : currency.toUpperCase(Locale.ROOT));
    }

    /** Serializes products for the note/rawSummary fields without exposing payload structure. */
    public static String summarize(List<Product> products) {
        return Json.compact(new com.google.gson.JsonArray());
    }
}
