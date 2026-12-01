package dev.payvouch.core.providers;

/** Status query result. Status is one of: accepted, rejected, not_found, unknown. */
public record StatusResult(String status, String providerRef, ProviderError error,
                           Long amountMinor, String currency) {

    public StatusResult(String status, String providerRef, ProviderError error) {
        this(status, providerRef, error, null, null);
    }
}
