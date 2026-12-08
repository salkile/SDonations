package com.salkile.sdonations.api.model;

/**
 * Lifecycle state of a stored transaction.
 *
 * <p>The state machine is intentionally linear for the purchase path and terminal for the
 * reversal path. A completed purchase is never rewritten by a failing secondary operation:
 * announcement and Discord delivery problems are tracked separately in the delivery tables.</p>
 */
public enum TransactionStatus {
    /** Accepted from a provider, not yet validated. */
    RECEIVED,
    /** Being validated / normalized. */
    VALIDATING,
    /** Validation failed; the payload was rejected. Terminal until manually retried. */
    REJECTED,
    /** Validated and waiting for the processing worker. */
    QUEUED,
    /** Rewards are being executed. */
    PROCESSING,
    /** Every reward operation finished. Terminal success state. */
    COMPLETED,
    /** Some reward operations succeeded, at least one failed permanently. Needs attention. */
    PARTIAL,
    /** Processing failed but a retry is scheduled. */
    RETRY_PENDING,
    /** Processing failed permanently. Needs attention. */
    FAILED,
    /** Money returned; revocation executed. */
    REFUNDED,
    /** Order cancelled by the store. */
    CANCELLED,
    /** Subscription ended and rewards were revoked. */
    REVOKED,
    /** Reversal event arrived for a purchase that is not known locally yet. */
    AWAITING_PURCHASE;

    public boolean isTerminal() {
        return this == COMPLETED || this == PARTIAL || this == FAILED || this == REJECTED
                || this == REFUNDED || this == CANCELLED || this == REVOKED;
    }

    public boolean isPurchaseLike() {
        return this == COMPLETED || this == PARTIAL;
    }

    /** True when the transaction represents money that was actually taken. */
    public boolean isPaid() {
        return this == COMPLETED || this == PARTIAL || this == PROCESSING || this == RETRY_PENDING
                || this == REFUNDED || this == REVOKED;
    }
}
