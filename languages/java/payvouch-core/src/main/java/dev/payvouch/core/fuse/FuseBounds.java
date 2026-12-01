package dev.payvouch.core.fuse;

/** Money-Flow Fuse bounds. */
public record FuseBounds(
        long maxTotalMinor,
        long maxRatePerHourMinor,
        double maxNewPayeeShare, // 0..1
        int maxUnknownOutcomes) { }
