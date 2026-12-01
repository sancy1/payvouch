package dev.payvouch.core.execution;

import dev.payvouch.core.providers.NextAction;
import dev.payvouch.core.providers.ProviderError;
import dev.payvouch.core.providers.ProviderErrorKind;

/**
 * Typed outcome of a provider call. Unknown is its own type: it has no retry operation.
 * A timeout, lost connection or unclear answer is Unknown, never failure.
 */
public record Outcome(OutcomeKind kind, String providerRef, ProviderError error, NextAction nextAction) {

    public Outcome(OutcomeKind kind, String providerRef, ProviderError error) {
        this(kind, providerRef, error, null);
    }

    public static Outcome succeeded(String providerRef) {
        return new Outcome(OutcomeKind.SUCCEEDED, providerRef, null, null);
    }

    public static Outcome succeeded(String providerRef, NextAction nextAction) {
        return new Outcome(OutcomeKind.SUCCEEDED, providerRef, null, nextAction);
    }

    public static Outcome rejected(ProviderError error) {
        return new Outcome(OutcomeKind.REJECTED, null, error, null);
    }

    public static Outcome unknown() {
        return unknown(null);
    }

    public static Outcome unknown(ProviderError error) {
        return new Outcome(OutcomeKind.UNKNOWN, null,
                error != null ? error : new ProviderError(ProviderErrorKind.UNKNOWN, null, "outcome unclear"), null);
    }
}
