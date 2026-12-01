package dev.payvouch.core.crypto;

/** A key version with lifecycle state. State: ACTIVE, RETIRED, REVOKED. */
public record KeyVersion(String id, int version, String state) { }
