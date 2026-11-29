namespace PayVouch.Core.Declines;

/// <summary>Decline classes (PV-12). Unknown is NOT a soft decline.</summary>
public enum DeclineClass { Hard, Soft, AuthenticationRequired, Unknown }

/// <summary>A decline classification decision, audited.</summary>
public sealed record DeclineDecision(DeclineClass Class, bool MayRetry, string Reason, string Source);

/// <summary>
/// Classifies provider declines. Conservative defaults with a dated source
/// (specification/errors.csv + specification/budget.md, 2026-11-29).
/// Hard declines are never retried on any provider. Authentication-required declines
/// need customer action, not a retry. Unknown declines are treated as soft per
/// errors.csv ("treat as soft; never as success") but are audited as Unknown.
/// </summary>
public static class DeclineClassifier
{
    public const string Source = "specification/errors.csv + specification/budget.md (2026-11-29)";

    // Conservative default mapping. Provider-specific tables arrive with reviewed profiles.
    private static readonly HashSet<string> HardCodes = new(StringComparer.OrdinalIgnoreCase)
    {
        "fraud", "fraudulent", "invalid_account", "invalid_card", "card_declined_fraud",
        "do_not_honor", "lost_card", "stolen_card", "pickup_card",
    };

    private static readonly HashSet<string> SoftCodes = new(StringComparer.OrdinalIgnoreCase)
    {
        "insufficient_funds", "issuer_timeout", "issuer_unavailable", "try_again_later",
        "processing_error", "card_velocity_exceeded",
    };

    private static readonly HashSet<string> AuthCodes = new(StringComparer.OrdinalIgnoreCase)
    {
        "authentication_required", "3ds_required", "cardholder_authentication",
    };

    public static DeclineDecision Classify(string? providerCode, string? providerMessage)
    {
        var code = providerCode ?? string.Empty;
        if (HardCodes.Contains(code))
            return new DeclineDecision(DeclineClass.Hard, false, $"hard decline: {code}", Source);
        if (AuthCodes.Contains(code))
            return new DeclineDecision(DeclineClass.AuthenticationRequired, false, $"authentication required: {code}", Source);
        if (SoftCodes.Contains(code))
            return new DeclineDecision(DeclineClass.Soft, true, $"soft decline: {code}", Source);
        // Unclassified: treat as soft per errors.csv, but audit as Unknown.
        return new DeclineDecision(DeclineClass.Unknown, true, $"unclassified decline: {code}", Source);
    }
}
