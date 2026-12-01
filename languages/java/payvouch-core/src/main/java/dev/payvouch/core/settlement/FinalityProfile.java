package dev.payvouch.core.settlement;

import java.time.Duration;
import java.time.Instant;

/** Finality profile per adapter. */
public record FinalityProfile(
        String adapterId,
        boolean canReverse,
        Duration reversalWindow,
        boolean finalityVerified,
        Instant reviewedAt) { }
