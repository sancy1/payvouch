namespace PayVouch.Core.Settlement;

/// <summary>Settlement stages.</summary>
public enum SettlementStage { Accepted, Authorised, Clearing, Settled, Reversed }

/// <summary>Finality profile per adapter.</summary>
public sealed record FinalityProfile(
    string AdapterId,
    bool CanReverse,
    TimeSpan ReversalWindow,
    bool FinalityVerified,
    DateTimeOffset? ReviewedAt);

/// <summary>
/// Settlement and finality model (PV-19). Each rail adapter declares what acceptance,
/// authorisation, clearing and settlement mean, whether they can be reversed and how
/// finality is verified. No new settlement guarantee is created.
/// </summary>
public static class FinalityModel
{
    /// <summary>May I release at this risk level? Query.</summary>
    public static bool MayRelease(FinalityProfile profile, SettlementStage stage, long amountMinor, long riskLimitMinor)
    {
        // Cannot release if finality not verified.
        if (!profile.FinalityVerified) return false;
        // Cannot release if stage is not settled.
        if (stage != SettlementStage.Settled) return false;
        // Cannot release if amount exceeds risk limit.
        if (amountMinor > riskLimitMinor) return false;
        return true;
    }

    /// <summary>Checks if a payment can be reversed.</summary>
    public static bool CanReverse(FinalityProfile profile, SettlementStage stage, DateTimeOffset settledAt, DateTimeOffset now)
    {
        if (!profile.CanReverse) return false;
        if (stage != SettlementStage.Settled) return false;
        return now < settledAt + profile.ReversalWindow;
    }
}
