namespace PayVouch.Core.Providers;

/// <summary>Declared capabilities of a provider adapter. Unsupported operations fail before any network call.</summary>
public sealed record ProviderCapabilities(
    bool Initiate,
    bool StatusQuery,
    bool WebhookVerification,
    bool Capture = false,
    bool Refund = false,
    bool Authorize = false,
    bool Void = false);

/// <summary>Shared error taxonomy. Adapters map provider-specific codes into these kinds.</summary>
public enum ProviderErrorKind
{
    InvalidRequest,
    Authentication,
    RateLimited,
    ProviderUnavailable,
    Timeout,
    Rejected,
    NotFound,
    Unknown,
}

/// <summary>A provider error in the shared taxonomy, keeping the provider's own code as evidence.</summary>
public sealed record ProviderError(ProviderErrorKind Kind, string? ProviderCode, string Message)
{
    /// <summary>Phase 1 minimal mapping; per-provider tables live in adapters and profiles.</summary>
    public static ProviderError FromProviderCode(string? providerCode, string message) =>
        new(providerCode switch
        {
            null => ProviderErrorKind.Unknown,
            var c when c.Contains("auth", StringComparison.OrdinalIgnoreCase) => ProviderErrorKind.Authentication,
            var c when c.Contains("rate", StringComparison.OrdinalIgnoreCase) => ProviderErrorKind.RateLimited,
            var c when c.Contains("unavailable", StringComparison.OrdinalIgnoreCase) => ProviderErrorKind.ProviderUnavailable,
            var c when c.Contains("timeout", StringComparison.OrdinalIgnoreCase) => ProviderErrorKind.Timeout,
            var c when c.Contains("not_found", StringComparison.OrdinalIgnoreCase) || c.Contains("not-found", StringComparison.OrdinalIgnoreCase) => ProviderErrorKind.NotFound,
            var c when c.Contains("declin", StringComparison.OrdinalIgnoreCase) || c.Contains("reject", StringComparison.OrdinalIgnoreCase) => ProviderErrorKind.Rejected,
            var c when c.Contains("invalid", StringComparison.OrdinalIgnoreCase) => ProviderErrorKind.InvalidRequest,
            _ => ProviderErrorKind.Unknown,
        }, providerCode, message);
}
