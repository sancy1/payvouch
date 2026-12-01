package dev.payvouch.core.security;

import java.util.concurrent.CompletableFuture;

/** Source of secrets (environment, vault, secret manager). Implementations must not log values. */
public interface SecretSource {
    /** Returns the current value of the named secret. Called on every use unless cached by the caller. */
    CompletableFuture<SecretString> get(String name);
}
