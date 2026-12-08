package com.salkile.sdonations.api.extension;

import com.salkile.sdonations.api.model.Transaction;

/**
 * Extension point for reward kinds other than the built-in {@code CONSOLE} / {@code MESSAGE}.
 *
 * <p>The reward rule in {@code rewards.yml} uses {@code type} to select the handler. A handler
 * never receives raw webhook data: it only sees the normalized {@link Transaction}.</p>
 */
public interface RewardType {

    /** Upper-case identifier used in configuration, e.g. {@code MYPLUGIN_API}. */
    String type();

    /** Executes the reward. Throwing marks the operation as failed and triggers the retry policy. */
    void execute(RewardContext context) throws Exception;

    /** Optional reversal; only called when revocation is enabled for the rule. */
    default void revoke(RewardContext context) throws Exception {
    }

    /** Parameters available to the handler. */
    interface RewardContext {
        Transaction transaction();

        /** Rule payload from configuration, already placeholder-expanded. */
        String payload();

        /** The player name the reward targets. */
        String playerName();

        /** Resolved player UUID, may be {@code null}. */
        String playerUuid();
    }
}
