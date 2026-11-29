package dev.payvouch.core.ports;

/** DRAFT contract. Confirm in sprint P0.4-S2 before building on it. */
public record InitiateRequest(String reference, long amountMinor, String currency) { }
