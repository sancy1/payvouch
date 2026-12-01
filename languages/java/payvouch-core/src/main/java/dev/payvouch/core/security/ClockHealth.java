package dev.payvouch.core.security;

/** Clock drift health check (PV-37). Compares local clock to a reference. */
public final class ClockHealth {
    public static final long MAX_SKEW_MS = 30_000; // 30 seconds

    private ClockHealth() { }

    public static boolean isHealthy(long localUnixMs, long referenceUnixMs) {
        return Math.abs(localUnixMs - referenceUnixMs) <= MAX_SKEW_MS;
    }

    public static long skewMs(long localUnixMs, long referenceUnixMs) {
        return localUnixMs - referenceUnixMs;
    }
}
