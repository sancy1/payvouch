package dev.payvouch.core.routing;

/** A routing candidate with explainable attributes. */
public record RoutingCandidate(
        String providerId,
        boolean eligible,
        long costMinor,
        double successRate, // 0..1
        boolean healthy) { }
