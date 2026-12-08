package com.salkile.sdonations.config;

import com.salkile.sdonations.util.RetryPolicy;

/** Queue sizes, worker counts and retry policy. */
public record ProcessingSettings(
        int queueCapacity,
        int workers,
        int rewardQueueCapacity,
        int rewardWorkers,
        int maxRewardAttempts,
        int baseRetrySeconds,
        int maxRetrySeconds,
        long recoveryIntervalSeconds,
        boolean processOnStartup,
        int commandTimeoutSeconds
) {
    public RetryPolicy retryPolicy() {
        return RetryPolicy.of(maxRewardAttempts, baseRetrySeconds, maxRetrySeconds);
    }
}
