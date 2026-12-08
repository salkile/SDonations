package com.salkile.sdonations.storage;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Storage abstraction for transactions, reward operations and side deliveries.
 *
 * <p>All methods return futures: implementations run the SQL off the server thread. The SQLite
 * implementation serializes writes internally, so callers never deal with lock contention.</p>
 */
public interface Storage extends AutoCloseable {

    void initialize() throws Exception;

    /* ----------------------------- transactions ----------------------------- */

    /**
     * Inserts a transaction unless the idempotency key already exists.
     *
     * @return the stored row (existing one when it was a duplicate)
     */
    CompletableFuture<InsertResult> insertIfAbsent(StoredTransaction transaction);

    CompletableFuture<Optional<StoredTransaction>> findByKey(String provider, String transactionId);

    CompletableFuture<Optional<StoredTransaction>> findById(long id);

    CompletableFuture<List<StoredTransaction>> query(TransactionQuery query);

    CompletableFuture<Long> count();

    CompletableFuture<Long> countByStatus(String status);

    CompletableFuture<Void> updateStatus(long id, String status, String note);

    CompletableFuture<Void> updateStatusAndNote(long id, String status, String note);

    /** Overwrites the mutable payload of a row (used when a purchase fulfils an early reversal). */
    CompletableFuture<Void> updateTransaction(StoredTransaction transaction);

    /** True when this provider event id was never seen before; records it as seen. */
    CompletableFuture<Boolean> recordWebhookEvent(String provider, String eventId, String eventType, String outcome);

    /* ------------------------------ reversals ------------------------------ */

    /**
     * Records a reversal event (refund/chargeback/subscription end). A reversal may arrive before
     * the purchase; it is stored so the purchase can pick it up later.
     */
    CompletableFuture<Boolean> recordReversal(String provider, String transactionId, String kind,
                                              String rawSummary, java.time.Instant occurredAt);

    CompletableFuture<Optional<ReversalRecord>> findPendingReversal(String provider, String transactionId);

    CompletableFuture<Void> markReversalApplied(long reversalId);

    CompletableFuture<List<ReversalRecord>> unappliedReversals();

    /* -------------------------- reward operations -------------------------- */

    /**
     * Persists the operations of a transaction. Operations already stored for the same
     * {@code operationId} key are skipped, which is what makes replays safe.
     */
    CompletableFuture<List<OperationRecord>> saveOperations(long transactionId, List<OperationRecord> operations);

    CompletableFuture<List<OperationRecord>> operationsFor(long transactionId);

    CompletableFuture<List<OperationRecord>> operationsInState(List<OperationState> states, int limit);

    CompletableFuture<List<OperationRecord>> dueOperations(java.time.Instant now, int limit);

    CompletableFuture<Void> updateOperation(long id, OperationState state, int attempts, String lastError,
                                            java.time.Instant availableAt);

    CompletableFuture<Long> countOperationsInState(String state);

    /** Operations currently deferred because the player was offline. */
    CompletableFuture<List<OperationRecord>> operationsForPlayer(String playerName, String playerUuid);

    /* ----------------------------- deliveries ------------------------------ */

    CompletableFuture<DeliveryRecord> upsertDelivery(long transactionId, String channel, OperationState state,
                                                     int attempts, String lastError);

    CompletableFuture<List<DeliveryRecord>> deliveriesFor(long transactionId);

    CompletableFuture<List<DeliveryRecord>> pendingDeliveries(String channel, int limit);

    /* ------------------------------ maintenance ---------------------------- */

    CompletableFuture<Integer> purgeOlderThan(java.time.Instant cutoff);

    /** Result of an idempotent insert. */
    record InsertResult(StoredTransaction transaction, boolean inserted) {
    }

    /** A stored reversal event. */
    record ReversalRecord(long id, String provider, String transactionId, String kind, String rawSummary,
                          java.time.Instant occurredAt, boolean applied) {
    }
}
