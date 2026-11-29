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
    /// <summary>Creates a customer action with expiry and resumption token.</summary>
    public static CustomerAction CreateAction(ActionKind kind, string url, string operationRef, TimeSpan ttl)
    {
        ValidateUrl(url);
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
    /// </summary>
    public static void ValidateUrl(string url)
    {
        if (string.IsNullOrWhiteSpace(url)) throw new ArgumentException("URL required", nameof(url));
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri)) throw new ArgumentException("Invalid URL", nameof(url));
        if (uri.Scheme != Uri.UriSchemeHttps) throw new ArgumentException("Only https URLs allowed", nameof(url));
        if (url.Contains("javascript:", StringComparison.OrdinalIgnoreCase)) throw new ArgumentException("javascript: not allowed", nameof(url));
        if (url.Contains("data:", StringComparison.OrdinalIgnoreCase)) throw new ArgumentException("data: not allowed", nameof(url));
        if (url.StartsWith("//", StringComparison.Ordinal)) throw new ArgumentException("Protocol-relative URLs not allowed", nameof(url));
    }
}
