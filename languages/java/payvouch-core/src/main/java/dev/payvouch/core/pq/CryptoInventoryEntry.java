package dev.payvouch.core.pq;

/** Cryptographic inventory entry. */
public record CryptoInventoryEntry(String algorithm, String purpose, String library, String status) { }
