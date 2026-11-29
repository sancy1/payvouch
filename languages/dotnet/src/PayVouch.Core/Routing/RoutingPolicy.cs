using PayVouch.Core.Permits;
using PayVouch.Core.Providers;

namespace PayVouch.Core.Routing;

/// <summary>A routing candidate with explainable attributes.</summary>
public sealed record RoutingCandidate(
    string ProviderId,
    bool Eligible,
    long CostMinor,
    double SuccessRate, // 0..1
    bool Healthy);

/// <summary>A routing decision with an explainable reason.</summary>
public sealed record RouteDecision(string ProviderId, string Reason);

/// <summary>
/// Safe routing (PV-21). Chooses a provider by eligibility, cost, success rate and health.
/// Rules are explainable and versioned. Failover requires a permit; timeout alone never fails over.
/// </summary>
public static class RoutingPolicy
{
    public const int Version = 1;

    /// <summary>Selects the best eligible provider. Returns null if none eligible.</summary>
    public static RouteDecision? SelectProvider(IReadOnlyList<RoutingCandidate> candidates)
    {
        var eligible = candidates.Where(c => c.Eligible && c.Healthy).ToList();
        if (eligible.Count == 0) return null;

        // Rule 1: highest success rate.
        var best = eligible.OrderByDescending(c => c.SuccessRate).ThenBy(c => c.CostMinor).First();
        var reason = $"v{Version}: selected {best.ProviderId} (success={best.SuccessRate:F2}, cost={best.CostMinor}, healthy={best.Healthy})";
        return new RouteDecision(best.ProviderId, reason);
    }

    /// <summary>
    /// Failover guard: failover requires a permit. Timeout alone never fails over.
    /// </summary>
    public static bool CanFailover(ProviderProfile? profile, PermitEvidenceKind evidenceKind)
    {
        // Timeout is not a permit evidence kind; it never fails over.
        if (evidenceKind == PermitEvidenceKind.ResendSafe && profile is null) return false;
        return PermitPolicy.CanIssue(profile, evidenceKind);
    }
}

/// <summary>
/// Late success detector. If the first provider later succeeds after failover,
/// the second charge must be voided or refunded.
/// </summary>
public static class LateSuccessDetector
{
    /// <summary>
    /// Returns true if the first provider's late success requires a void/refund of the second.
    /// </summary>
    public static bool RequiresVoidOrRefund(bool firstProviderLateSuccess, bool secondProviderSucceeded)
    {
        // Only when the first provider late-succeeds AND the second already succeeded.
        return firstProviderLateSuccess && secondProviderSucceeded;
    }
}
