package com.salkile.sdonations.util;

import java.time.Duration;

/**
 * Fixed exponential backoff with a cap.
 *
 * @param maxAttempts total attempts including the first one
 * @param baseDelay   delay before the second attempt
 * @param maxDelay    upper bound of the computed delay
 */
public record RetryPolicy(int maxAttempts, Duration baseDelay, Duration maxDelay) {

    public static RetryPolicy of(int maxAttempts, int baseSeconds, int maxSeconds) {
        return new RetryPolicy(Math.max(1, maxAttempts),
                Duration.ofSeconds(Math.max(1, baseSeconds)),
                Duration.ofSeconds(Math.max(baseSeconds, maxSeconds)));
    }

    /** Delay before {@code attempt} (1-based); attempt 1 runs immediately. */
    public Duration delayBefore(int attempt) {
        if (attempt <= 1) {
            return Duration.ZERO;
        }
        long multiplier = 1L << Math.min(20, attempt - 2);
        long seconds = Math.min(maxDelay.toSeconds(), baseDelay.toSeconds() * multiplier);
        return Duration.ofSeconds(seconds);
    }

    public boolean canRetry(int attempt) {
        return attempt < maxAttempts;
    }
}
