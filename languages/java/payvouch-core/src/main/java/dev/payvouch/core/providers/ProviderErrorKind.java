package dev.payvouch.core.providers;

/** Shared error taxonomy. Adapters map provider-specific codes into these kinds. */
public enum ProviderErrorKind {
    INVALID_REQUEST,
    AUTHENTICATION,
    RATE_LIMITED,
    PROVIDER_UNAVAILABLE,
    TIMEOUT,
    REJECTED,
    NOT_FOUND,
    UNKNOWN
}
