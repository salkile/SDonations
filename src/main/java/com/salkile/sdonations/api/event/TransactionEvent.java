package com.salkile.sdonations.api.event;

import com.salkile.sdonations.api.model.Transaction;

/**
 * Base type for every event the plugin publishes on the Bukkit event bus.
 *
 * <p>Events are fired on the thread that changed the state — always an asynchronous worker, never
 * the server main thread. Listeners must therefore treat the event as read-only and must not touch
 * the world directly.</p>
 */
public abstract class TransactionEvent extends org.bukkit.event.Event {

    private static final org.bukkit.event.HandlerList HANDLERS = new org.bukkit.event.HandlerList();

    private final Transaction transaction;

    protected TransactionEvent(Transaction transaction) {
        this.transaction = transaction;
    }

    public Transaction transaction() {
        return transaction;
    }

    @Override
    public org.bukkit.event.HandlerList getHandlers() {
        return HANDLERS;
    }

    public static org.bukkit.event.HandlerList getHandlerList() {
        return HANDLERS;
    }

    /** Fired once a purchase was validated and persisted, before rewards run. */
    public static final class Received extends TransactionEvent {
        public Received(Transaction transaction) {
            super(transaction);
        }
    }

    /** Fired after all reward operations completed successfully. */
    public static final class Completed extends TransactionEvent {
        public Completed(Transaction transaction) {
            super(transaction);
        }
    }

    /** Fired when reward delivery partially or fully failed. */
    public static final class Failed extends TransactionEvent {
        private final String reason;

        public Failed(Transaction transaction, String reason) {
            super(transaction);
            this.reason = reason;
        }

        public String reason() {
            return reason;
        }
    }

    /** Fired when a refund, chargeback or subscription end was applied. */
    public static final class Reversed extends TransactionEvent {
        public Reversed(Transaction transaction) {
            super(transaction);
        }
    }
}
