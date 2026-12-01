package dev.payvouch.storage.postgres;

import java.time.Duration;

/** Operational signals in payment language. No personal data in telemetry. */
public record OperationalSignals(Duration oldestUnknownAge, long duplicateWebhookCount,
                                 Duration webhookLag) { }
