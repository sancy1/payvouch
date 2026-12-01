package dev.payvouch.core.providers;

public record InitiateResult(boolean accepted, String providerRef, ProviderError error, NextAction nextAction) {

    public InitiateResult(boolean accepted, String providerRef, ProviderError error) {
        this(accepted, providerRef, error, null);
    }

    public static InitiateResult ok(String providerRef) {
        return new InitiateResult(true, providerRef, null, null);
    }

    public static InitiateResult ok(String providerRef, NextAction nextAction) {
        return new InitiateResult(true, providerRef, null, nextAction);
    }

    public static InitiateResult fail(ProviderError error) {
        return new InitiateResult(false, null, error, null);
    }
}
