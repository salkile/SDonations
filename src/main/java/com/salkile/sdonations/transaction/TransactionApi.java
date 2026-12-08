package com.salkile.sdonations.transaction;

import com.salkile.sdonations.api.TransactionService;
import com.salkile.sdonations.api.model.PurchaseEvent;
import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.storage.Storage;
import com.salkile.sdonations.storage.TransactionQuery;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/**
 * Public, storage-independent transaction access.
 *
 * <p>Extensions only ever see normalized transactions. {@link #submit(PurchaseEvent)} runs the full
 * pipeline (validation, deduplication, rewards), which is why it cannot be used to bypass rules.</p>
 */
public final class TransactionApi implements TransactionService {

    private final Plugin plugin;
    private final Storage storage;
    private final TransactionProcessor processor;

    public TransactionApi(Plugin plugin, Storage storage, TransactionProcessor processor) {
        this.plugin = plugin;
        this.storage = storage;
        this.processor = processor;
    }

    @Override
    public CompletableFuture<Optional<Transaction>> byTransactionId(String provider, String transactionId) {
        if (provider == null || transactionId == null) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return storage.findByKey(provider.toLowerCase(java.util.Locale.ROOT), transactionId)
                .thenApply(optional -> optional.map(com.salkile.sdonations.storage.StoredTransaction::toTransaction));
    }

    @Override
    public CompletableFuture<Optional<Transaction>> byLocalId(long id) {
        return storage.findById(id)
                .thenApply(optional -> optional.map(com.salkile.sdonations.storage.StoredTransaction::toTransaction));
    }

    @Override
    public CompletableFuture<List<Transaction>> recent(int limit) {
        return storage.query(TransactionQuery.recent(Math.max(1, Math.min(200, limit))))
                .thenApply(rows -> rows.stream()
                        .map(com.salkile.sdonations.storage.StoredTransaction::toTransaction).toList());
    }

    @Override
    public CompletableFuture<Optional<Transaction>> submit(PurchaseEvent event) {
        return processor.accept(event);
    }

    /** True while the plugin is enabled; extensions may poll this before using the API. */
    public boolean available() {
        return plugin.isEnabled();
    }
}
