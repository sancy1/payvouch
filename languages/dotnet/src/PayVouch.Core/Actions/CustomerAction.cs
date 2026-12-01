namespace PayVouch.Core.Actions;

/// <summary>Typed customer action kinds (PV-24).</summary>
public enum ActionKind { Redirect, Otp, BankAppApproval, WaitForTransfer, ThreeDSecure }

/// <summary>A typed next action with expiry and resumption.</summary>
public sealed record CustomerAction(
    string ActionId,
    ActionKind Kind,
    string Url,
    DateTimeOffset ExpiresAt,
    string ResumptionCode,
    string OperationRef);

/// <summary>
/// Customer-action orchestration (PV-24). Handles redirects, 3-D Secure challenges,
/// OTP entry, bank-app approval and waiting for a transfer as one typed flow.
/// The library does not run 3-D Secure; it orchestrates the provider-run challenge.
/// </summary>
public sealed class ActionOrchestrator
{
    /// <summary>
    /// Creates a customer action with expiry and resumption token.
    /// </summary>
    /// <param name="kind">The action kind.</param>
    /// <param name="url">The customer-facing URL (https only).</param>
    /// <param name="operationRef">The operation this action belongs to.</param>
    /// <param name="ttl">Time-to-live for the action.</param>
    /// <param name="allowedHosts">
    /// Optional host allow-list. When supplied, the URL host must match one of these
    /// hosts (case-insensitive). When null, only the scheme is checked — callers that
    /// surface this URL to users SHOULD supply an allow-list to prevent open redirects.
    /// </param>
    public static CustomerAction CreateAction(ActionKind kind, string url, string operationRef, TimeSpan ttl, IReadOnlyList<string>? allowedHosts = null)
    {
        ValidateUrl(url, allowedHosts);
        return new CustomerAction(
            ActionId: "act_" + Guid.NewGuid().ToString("N"),
            Kind: kind,
            Url: url,
            ExpiresAt: DateTimeOffset.UtcNow + ttl,
            ResumptionCode: Guid.NewGuid().ToString("N"),
            OperationRef: operationRef);
    }

    /// <summary>Checks if an action is expired.</summary>
    public static bool IsExpired(CustomerAction action, DateTimeOffset now) => now >= action.ExpiresAt;

    /// <summary>
    /// Validates a return from the customer. Forged returns are rejected:
    /// the resumption token must match and the action must not be expired.
    /// Server-side confirmation happens separately (PaymentConfirmer).
    /// </summary>
    public static bool ValidateReturn(CustomerAction action, string ResumptionCode, DateTimeOffset now)
    {
        if (IsExpired(action, now)) return false;
        return string.Equals(action.ResumptionCode, ResumptionCode, StringComparison.Ordinal);
    }

    /// <summary>
    /// Open-redirect guard: only https URLs, no javascript:, no data:, no protocol-relative.
    /// When <paramref name="allowedHosts"/> is supplied, the URL host must be in the list.
    /// </summary>
    public static void ValidateUrl(string url, IReadOnlyList<string>? allowedHosts = null)
    {
        if (string.IsNullOrWhiteSpace(url)) throw new ArgumentException("URL required", nameof(url));
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri)) throw new ArgumentException("Invalid URL", nameof(url));
        if (uri.Scheme != Uri.UriSchemeHttps) throw new ArgumentException("Only https URLs allowed", nameof(url));
        if (url.Contains("javascript:", StringComparison.OrdinalIgnoreCase)) throw new ArgumentException("javascript: not allowed", nameof(url));
        if (url.Contains("data:", StringComparison.OrdinalIgnoreCase)) throw new ArgumentException("data: not allowed", nameof(url));
        if (url.StartsWith("//", StringComparison.Ordinal)) throw new ArgumentException("Protocol-relative URLs not allowed", nameof(url));
        if (allowedHosts is not null && !Security.InputLimits.IsAllowedOutbound(url, allowedHosts))
            throw new ArgumentException("URL host is not in the allow-list", nameof(url));
    }
}
