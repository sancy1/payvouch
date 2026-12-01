package dev.payvouch.core.providers;

/** A provider error in the shared taxonomy, keeping the provider's own code as evidence. */
public record ProviderError(ProviderErrorKind kind, String providerCode, String message) {

    /** Phase 1 minimal mapping; per-provider tables live in adapters and profiles. */
    public static ProviderError fromProviderCode(String providerCode, String message) {
        ProviderErrorKind kind;
        if (providerCode == null) {
            kind = ProviderErrorKind.UNKNOWN;
        } else {
            String c = providerCode.toLowerCase();
            if (c.contains("auth")) kind = ProviderErrorKind.AUTHENTICATION;
            else if (c.contains("rate")) kind = ProviderErrorKind.RATE_LIMITED;
            else if (c.contains("unavailable")) kind = ProviderErrorKind.PROVIDER_UNAVAILABLE;
            else if (c.contains("timeout")) kind = ProviderErrorKind.TIMEOUT;
            else if (c.contains("not_found") || c.contains("not-found")) kind = ProviderErrorKind.NOT_FOUND;
            else if (c.contains("declin") || c.contains("reject")) kind = ProviderErrorKind.REJECTED;
            else if (c.contains("invalid")) kind = ProviderErrorKind.INVALID_REQUEST;
            else kind = ProviderErrorKind.UNKNOWN;
        }
        return new ProviderError(kind, providerCode, message);
    }
}
