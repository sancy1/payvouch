package dev.payvouch.core.payee;

/** Payee verification result with details. */
public record PayeeVerification(PayeeVerificationKind kind, String accountName, String reason) { }
