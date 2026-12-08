package com.salkile.sdonations.api.model;

/**
 * Semantics of an incoming store event. Providers differ in what they emit, so every connector
 * maps its native events onto one of these kinds before the core sees them.
 */
public enum TransactionKind {
    /** A one-off purchase that was paid. Rewards are delivered. */
    PURCHASE,
    /** The first charge of a subscription. Rewards are delivered. */
    SUBSCRIPTION_STARTED,
    /** A renewal charge of a subscription. Rewards are delivered again. */
    SUBSCRIPTION_RENEWED,
    /** The customer asked to cancel; the paid period is still running, nothing is revoked yet. */
    SUBSCRIPTION_CANCELLATION_REQUESTED,
    /** A pending cancellation was aborted; the subscription renews as usual. */
    SUBSCRIPTION_CANCELLATION_ABORTED,
    /** A subscription ended. Revocation applies according to configuration. */
    SUBSCRIPTION_ENDED,
    /** The money was returned. Revocation applies according to configuration. */
    REFUND,
    /** A chargeback / dispute lost. Treated like a refund but tracked separately. */
    CHARGEBACK,
    /** A payment was declined. No rewards were ever delivered. */
    PAYMENT_DECLINED,
    /** An order was cancelled before it was paid. No rewards were ever delivered. */
    ORDER_CANCELLED
}
