package dev.payvouch.core.custody;

import java.time.Instant;

/** A signing request to a custody provider. */
public record SigningRequest(
        String requestId,
        String intentDigest,
        String payload,
        String provider,
        Instant createdAt) { }
