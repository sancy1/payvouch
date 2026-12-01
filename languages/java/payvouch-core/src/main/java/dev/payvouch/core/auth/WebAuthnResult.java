package dev.payvouch.core.auth;

/** WebAuthn result. */
public record WebAuthnResult(boolean success, String credentialId, String challengeRef, String failureReason) { }
