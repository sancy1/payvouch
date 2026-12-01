package dev.payvouch.core.devices;

/** Platform attestation result. */
public record AttestationResult(boolean attested, String platform, String reason) { }
