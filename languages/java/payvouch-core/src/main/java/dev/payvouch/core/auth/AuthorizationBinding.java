package dev.payvouch.core.auth;

/** Bound fields for transaction authorisation (PV-28). */
public record AuthorizationBinding(
        long amountMinor,
        String currency,
        String payeeRef,
        String merchantRef,
        String operationRef) { }
