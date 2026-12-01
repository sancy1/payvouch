package dev.payvouch.core.auth;

import java.time.Instant;

/** Emergency override record (logged). */
public record EmergencyOverride(
        String overrideId,
        String digest,
        String justification,
        Instant at,
        String approvedBy) { }
