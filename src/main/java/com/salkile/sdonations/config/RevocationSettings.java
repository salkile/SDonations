package com.salkile.sdonations.config;

import java.util.List;

/**
 * Revocation behaviour for a reward rule.
 *
 * @param enabled           execute the revocation operations
 * @param onRefund          revoke when the money was returned
 * @param onChargeback      revoke on a lost dispute
 * @param onSubscriptionEnd revoke when a subscription ends
 * @param onCancellation    revoke immediately on a cancellation request (normally false: the paid
 *                          period is still running)
 * @param operations        reversal commands
 * @param notifyPlayer      tell the player
 * @param notifyAdmins      alert staff online
 */
public record RevocationSettings(
        boolean enabled,
        boolean onRefund,
        boolean onChargeback,
        boolean onSubscriptionEnd,
        boolean onCancellation,
        List<RewardOperation> operations,
        boolean notifyPlayer,
        boolean notifyAdmins
) {
    public RevocationSettings {
        operations = operations == null ? List.of() : List.copyOf(operations);
    }

    public boolean appliesTo(com.salkile.sdonations.api.model.TransactionKind kind) {
        if (!enabled) {
            return false;
        }
        return switch (kind) {
            case REFUND -> onRefund;
            case CHARGEBACK -> onChargeback;
            case SUBSCRIPTION_ENDED -> onSubscriptionEnd;
            case SUBSCRIPTION_CANCELLATION_REQUESTED -> onCancellation;
            default -> false;
        };
    }

    public static RevocationSettings disabled() {
        return new RevocationSettings(false, false, false, false, false, List.of(), false, false);
    }
}
