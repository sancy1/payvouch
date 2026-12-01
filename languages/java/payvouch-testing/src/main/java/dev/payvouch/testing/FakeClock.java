package dev.payvouch.testing;

import java.time.Duration;
import java.time.Instant;

/** A controllable clock for tests. */
public final class FakeClock {
    private Instant now;

    public FakeClock(Instant start) {
        this.now = start;
    }

    public FakeClock() {
        this(Instant.parse("2026-01-01T00:00:00Z"));
    }

    public Instant getUtcNow() {
        return now;
    }

    public void advance(Duration by) {
        now = now.plus(by);
    }

    public void set(Instant value) {
        now = value;
    }
}
