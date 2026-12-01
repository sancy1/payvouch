package dev.payvouch.core.providers;

/** Declared capabilities of a provider adapter. Unsupported operations fail before any network call. */
public record ProviderCapabilities(
        boolean initiate,
        boolean statusQuery,
        boolean webhookVerification,
        boolean capture,
        boolean refund,
        boolean authorize,
        boolean void_) {

    public ProviderCapabilities(boolean initiate, boolean statusQuery, boolean webhookVerification) {
        this(initiate, statusQuery, webhookVerification, false, false, false, false);
    }
}
