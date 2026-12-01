package dev.payvouch.core.devices;

import java.time.Instant;

/** A device payment intent created by server. */
public record DeviceIntent(
        String intentId,
        String deviceId,
        long amountMinor,
        String currency,
        String payeeRef,
        String sessionId,
        Instant createdAt,
        boolean attested) { }
