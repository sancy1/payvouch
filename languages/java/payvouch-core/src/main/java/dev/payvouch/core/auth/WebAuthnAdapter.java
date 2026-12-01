package dev.payvouch.core.auth;

import java.util.concurrent.CompletableFuture;

/** WebAuthn adapter interface. Mature library implements this; we do not implement WebAuthn. */
public interface WebAuthnAdapter {
    CompletableFuture<WebAuthnResult> beginRegistration(String userRef);
    CompletableFuture<WebAuthnResult> finishRegistration(String userRef, String credentialId);
    CompletableFuture<WebAuthnResult> beginAuthentication(String userRef);
    CompletableFuture<WebAuthnResult> finishAuthentication(String userRef, String credentialId);
}
