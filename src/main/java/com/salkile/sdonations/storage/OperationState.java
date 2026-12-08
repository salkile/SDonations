package com.salkile.sdonations.storage;

/** State of a single reward operation. */
public enum OperationState {
    /** Persisted, not executed yet. */
    PENDING,
    /** Currently executing (a crash in this state is reported as ambiguous). */
    RUNNING,
    /** Executed successfully. Never downgraded by a later failure. */
    COMPLETED,
    /** Failed and waiting for the next attempt. */
    RETRY_PENDING,
    /** Failed permanently after exhausting the retry policy. */
    FAILED,
    /** Deferred until the player is online again. */
    DEFERRED_OFFLINE,
    /** The outcome is unknown (interrupted mid-execution) and must be reviewed by an admin. */
    AMBIGUOUS,
    /** Administrator skipped the operation. */
    SKIPPED
}
