package com.salkile.sdonations.storage;

import java.time.Instant;

/**
 * One reward (or revocation) operation attempt.
 *
 * @param id              row id
 * @param transactionId   owning local transaction id
 * @param ruleId          reward rule that produced the operation
 * @param operationId     stable operation id ({@code ruleId-key})
 * @param kind            {@code REWARD} or {@code REVOKE}
 * @param type            {@code CONSOLE} / {@code MESSAGE} / extension type
 * @param payload         command or message to run
 * @param playerName      target player
 * @param state           see {@link OperationState}
 * @param attempts        attempts performed so far
 * @param lastError       last failure message, may be {@code null}
 * @param updatedAt       last state change
 * @param availableAt     earliest time the operation may run again
 */
public record OperationRecord(
        long id,
        long transactionId,
        String ruleId,
        String operationId,
        String kind,
        String type,
        String payload,
        String playerName,
        OperationState state,
        int attempts,
        String lastError,
        Instant updatedAt,
        Instant availableAt
) {
}
