package com.salkile.sdonations.storage;

import com.salkile.sdonations.api.model.Product;
import com.salkile.sdonations.api.model.Transaction;
import com.salkile.sdonations.api.model.TransactionKind;
import com.salkile.sdonations.api.model.TransactionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/** Row of the {@code transactions} table, converted on demand into the API record. */
public record StoredTransaction(
        long id,
        String provider,
        String transactionId,
        TransactionKind kind,
        TransactionStatus status,
        String playerName,
        String playerUuid,
        BigDecimal amount,
        String currency,
        List<Product> products,
        Instant createdAt,
        Instant updatedAt,
        String eventId,
        String note,
        String subscriptionReference
) {

    public Transaction toTransaction() {
        return new Transaction(id, provider, transactionId, kind, status, playerName, playerUuid, amount,
                currency, products, createdAt, updatedAt, eventId, note);
    }
}
