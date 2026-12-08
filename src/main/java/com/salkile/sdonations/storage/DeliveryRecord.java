package com.salkile.sdonations.storage;

import java.time.Instant;

/**
 * Outcome of a non-critical side delivery (Discord announcement).
 *
 * @param transactionId owning transaction
 * @param channel       delivery channel, currently {@code discord}
 * @param state         {@link OperationState#COMPLETED}, {@link OperationState#FAILED},
 *                      {@link OperationState#RETRY_PENDING} or {@link OperationState#PENDING}
 */
public record DeliveryRecord(long transactionId, String channel, OperationState state, int attempts,
                             String lastError, Instant updatedAt) {
}
