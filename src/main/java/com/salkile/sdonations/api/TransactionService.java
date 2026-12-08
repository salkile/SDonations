package com.salkile.sdonations.api;

import com.salkile.sdonations.api.model.PurchaseEvent;
import com.salkile.sdonations.api.model.Transaction;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Read access to stored transactions plus the injection point used by extensions that produce
 * events outside of a webhook (manual deliveries, migrations, testing).
 *
 * <p>Only normalized events are accepted: a webhook payload can never be pushed through this API
 * without passing validation, deduplication and the configured reward rules.</p>
 */
public interface TransactionService {

    CompletableFuture<Optional<Transaction>> byTransactionId(String provider, String transactionId);

    CompletableFuture<Optional<Transaction>> byLocalId(long id);

    CompletableFuture<List<Transaction>> recent(int limit);

    /**
     * Submits a normalized event as if it had been received from a webhook.
     *
     * @return the persisted transaction, or empty when it was detected as a duplicate
     */
    CompletableFuture<Optional<Transaction>> submit(PurchaseEvent event);
}
