package dev.payvouch.storage.postgres;

import java.time.Duration;
import java.util.List;

/** Backoff schedule for resolution attempts (reads only; never writes money). */
public final class ResolverSchedule {
    private static final Duration[] DELAYS = {
            Duration.ofMinutes(1),
            Duration.ofMinutes(5),
            Duration.ofMinutes(15),
            Duration.ofHours(1),
            Duration.ofHours(6),
            Duration.ofHours(24),
    };

    private ResolverSchedule() { }

    public static Duration nextDelay(int attempt) {
        return DELAYS[Math.min(attempt, DELAYS.length - 1)];
    }
}
