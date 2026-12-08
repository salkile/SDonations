package com.salkile.sdonations.api.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Envelope describing what a provider connector understood from an incoming webhook.
 *
 * <p>Connectors return this from {@code StoreConnector#parse}. The core then persists it and runs
 * the configured reward rules. This type is deliberately free of any provider payload structure.</p>
 */
public record PurchaseEvent(
        String provider,
        String transactionId,
        TransactionKind kind,
        String playerName,
        String playerUuid,
        BigDecimal amount,
        String currency,
        List<Product> products,
        Instant occurredAt,
        String eventId,
        String subscriptionReference,
        String rawSummary
) {
    public PurchaseEvent {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(transactionId, "transactionId");
        Objects.requireNonNull(kind, "kind");
        products = products == null ? List.of() : List.copyOf(products);
        if (amount == null) {
            amount = BigDecimal.ZERO;
        }
        if (occurredAt == null) {
            occurredAt = Instant.now();
        }
    }

    /** True when this event can deliver rewards. */
    public boolean grantsRewards() {
        return kind == TransactionKind.PURCHASE
                || kind == TransactionKind.SUBSCRIPTION_STARTED
                || kind == TransactionKind.SUBSCRIPTION_RENEWED;
    }

    /** True when this event may trigger a reward revocation. */
    public boolean revokesRewards() {
        return kind == TransactionKind.REFUND
                || kind == TransactionKind.CHARGEBACK
                || kind == TransactionKind.SUBSCRIPTION_ENDED;
    }

    public String idempotencyKey() {
        return provider + ':' + transactionId;
    }
}
