package dev.payvouch.core.auth;

import java.util.concurrent.CompletableFuture;

/** Identity provider adapter. No WebAuthn implementation here. */
public interface IdentityProvider {
    CompletableFuture<AuthResult> authenticate(String userRef);
    CompletableFuture<AuthResult> stepUp(String userRef, String challengeRef);
}
