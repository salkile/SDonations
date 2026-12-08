package com.salkile.sdonations.api.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Immutable, provider-independent view of a store transaction.
 *
 * @param id             local database id, {@code 0} when the transaction was never persisted
 * @param provider       provider key, e.g. {@code tebex}
 * @param transactionId  provider-side transaction identifier (idempotency boundary)
 * @param kind           semantic event kind
 * @param status         lifecycle state
 * @param playerName     in-game name as reported by the store
 * @param playerUuid     UUID resolved by the plugin, may be {@code null} for unknown players
 * @param amount         paid amount
 * @param currency       ISO currency code
 * @param products       purchased products
 * @param createdAt      purchase timestamp reported by the provider
 * @param updatedAt      local timestamp of the last state change
 * @param eventId        provider event identifier used for duplicate webhook detection
 * @param note           free-form note (failure reason, reversal origin, ...)
 */
public record Transaction(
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
        String note
) {
    public Transaction {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(transactionId, "transactionId");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(status, "status");
        products = products == null ? List.of() : List.copyOf(products);
    }

    /** Unique idempotency key: provider plus the provider's transaction id. */
    public String idempotencyKey() {
        return provider + ':' + transactionId;
    }

    public String productNames() {
        return products.stream().map(Product::name).reduce((a, b) -> a + ", " + b).orElse("Unknown product");
    }

    public String primaryProductId() {
        return products.isEmpty() ? "" : products.getFirst().id();
    }
}
