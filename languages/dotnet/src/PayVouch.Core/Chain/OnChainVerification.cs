namespace PayVouch.Core.Chain;

/// <summary>A chain and token allow-list entry.</summary>
public sealed record ChainToken(string Chain, string Asset, bool Allowed);

/// <summary>A finality policy.</summary>
public sealed record FinalityPolicy(string Chain, int ConfirmationsRequired, bool ReorgPossible);

/// <summary>An on-chain transfer.</summary>
public sealed record OnChainTransfer(
    string TxHash,
    string Chain,
    string Asset,
    string From,
    string To,
    long AmountMinor,
    int Confirmations,
    bool Reorged = false);

/// <summary>
/// On-chain verification and finality (PV-50). Verifies inclusion, recipient, asset
/// and amount, and applies network-specific finality, including reorganisation.
/// Verification only.
/// </summary>
public static class OnChainVerification
{
    /// <summary>Default allow-list.</summary>
    public static IReadOnlyList<ChainToken> DefaultAllowList => new List<ChainToken>
    {
        new("ethereum", "USDC", true),
        new("ethereum", "USDT", true),
        new("polygon", "USDC", true),
        new("ethereum", "FAKE", false), // look-alike asset
    };

    /// <summary>Default finality policies.</summary>
    public static IReadOnlyList<FinalityPolicy> DefaultFinalityPolicies => new List<FinalityPolicy>
    {
        new("ethereum", 12, true),
        new("polygon", 128, true),
    };

    /// <summary>Verifies a transfer: chain/token allowed, recipient matches, amount matches, finality met.</summary>
    public static bool Verify(OnChainTransfer transfer, string expectedTo, long expectedAmountMinor, IReadOnlyList<ChainToken>? allowList = null, IReadOnlyList<FinalityPolicy>? policies = null)
    {
        allowList ??= DefaultAllowList;
        policies ??= DefaultFinalityPolicies;

        // Check allow-list.
        var allowed = allowList.Any(c => c.Chain == transfer.Chain && c.Asset == transfer.Asset && c.Allowed);
        if (!allowed) return false;

        // Check recipient and amount.
        if (transfer.To != expectedTo) return false;
        if (transfer.AmountMinor != expectedAmountMinor) return false;

        // Check finality.
        var policy = policies.FirstOrDefault(p => p.Chain == transfer.Chain);
        if (policy is null) return false;
        if (transfer.Confirmations < policy.ConfirmationsRequired) return false;

        // Check reorg.
        if (transfer.Reorged) return false;

        return true;
    }
}
