package dev.payvouch.providers;

import java.time.Duration;

/** Resilience options for the payment-safe pipeline. Conservative defaults. */
public record ResilienceOptions(
        int maxConcurrentWrites,
        int maxConcurrentReads,
        int rateLimitWritesPerSecond,
        int rateLimitReadsPerSecond,
        int breakerFailureThreshold,
        Duration breakerSamplingDuration,
        Duration breakerBreakDuration,
        int readRetryMaxAttempts,
        Duration readRetryBaseDelay,
        Duration writeTimeout,
        Duration readTimeout) {

    public ResilienceOptions {
        if (maxConcurrentWrites <= 0) throw new IllegalArgumentException("maxConcurrentWrites must be positive");
        if (maxConcurrentReads <= 0) throw new IllegalArgumentException("maxConcurrentReads must be positive");
    }

    public static ResilienceOptions defaults() {
        return new ResilienceOptions(32, 64, 50, 200, 5,
                Duration.ofSeconds(30), Duration.ofSeconds(30), 3,
                Duration.ofMillis(200), Duration.ofSeconds(10), Duration.ofSeconds(5));
    }
}
