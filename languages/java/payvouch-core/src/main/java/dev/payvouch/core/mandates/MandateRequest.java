package dev.payvouch.core.mandates;

import java.time.Instant;

/** A payment request under a mandate. */
public record MandateRequest(
        String mandateId,
        long amountMinor,
        String payeeRef,
        String category,
        String deviceId,
        Instant now) { }
