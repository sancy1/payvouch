package dev.payvouch.storage.postgres;

/** Fuse limits for the Money-Flow Fuse (IN-05). */
public record FuseLimits(long totalLimitMinor, int rateLimitPerMinute, int windowMinutes) {

    /** Conservative defaults. */
    public static final FuseLimits DEFAULT = new FuseLimits(10_000_000L, 1000, 60);

    public FuseLimits(long totalLimitMinor, int rateLimitPerMinute) {
        this(totalLimitMinor, rateLimitPerMinute, 60);
    }
}
