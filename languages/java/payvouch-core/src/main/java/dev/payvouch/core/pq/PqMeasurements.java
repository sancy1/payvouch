package dev.payvouch.core.pq;

/** Measurements for hybrid signatures. */
public record PqMeasurements(long signatureSizeBytes, double verificationLatencyMs, double signingLatencyMs) { }
