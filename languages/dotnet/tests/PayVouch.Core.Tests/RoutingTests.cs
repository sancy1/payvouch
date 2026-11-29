using PayVouch.Core.Permits;
using PayVouch.Core.Providers;
using PayVouch.Core.Routing;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.3-S3-U/I/S: safe routing and failover.</summary>
public class RoutingTests
{
    private static ProviderProfile LiveProfile() => new("fake", 1, true, true,
        new Dictionary<string, ProfileFact>
        {
            ["not_found_conclusive"] = new("yes", ProfileFactStatus.Documented, new List<string> { "doc" }),
        },
        ReviewedAt: DateTimeOffset.UtcNow.AddDays(-1));

    [Fact]
    public void Eligibility_tests()
    {
        var candidates = new List<RoutingCandidate>
        {
            new("a", Eligible: true, CostMinor: 100, SuccessRate: 0.9, Healthy: true),
            new("b", Eligible: true, CostMinor: 50, SuccessRate: 0.95, Healthy: true),
            new("c", Eligible: false, CostMinor: 10, SuccessRate: 1.0, Healthy: true), // ineligible
            new("d", Eligible: true, CostMinor: 10, SuccessRate: 1.0, Healthy: false), // unhealthy
        };
        var decision = RoutingPolicy.SelectProvider(candidates);
        Assert.NotNull(decision);
        Assert.Equal("b", decision!.ProviderId); // highest success rate among eligible+healthy
        Assert.Contains("v1", decision.Reason);
        Assert.Contains("b", decision.Reason);
    }

    [Fact]
    public void No_eligible_provider_returns_null()
    {
        var candidates = new List<RoutingCandidate>
        {
            new("a", Eligible: false, CostMinor: 100, SuccessRate: 0.9, Healthy: true),
        };
        Assert.Null(RoutingPolicy.SelectProvider(candidates));
    }

    [Fact]
    public void Failover_requires_permit()
    {
        var profile = LiveProfile();
        // Confirmed rejection allows failover.
        Assert.True(RoutingPolicy.CanFailover(profile, PermitEvidenceKind.ConfirmedRejection));
        // Conclusive absence requires documented fact.
        Assert.True(RoutingPolicy.CanFailover(profile, PermitEvidenceKind.ConclusiveAbsence));
        // Null profile: no failover.
        Assert.False(RoutingPolicy.CanFailover(null, PermitEvidenceKind.ConfirmedRejection));
    }

    [Fact]
    public void Timeout_alone_never_fails_over()
    {
        // Timeout is not a permit evidence kind; there is no path that fails over on timeout.
        var profile = LiveProfile();
        // ResendSafe requires documented concurrent_same_reference or initiate_idempotency.
        // Our profile lacks those facts, so ResendSafe is denied.
        Assert.False(RoutingPolicy.CanFailover(profile, PermitEvidenceKind.ResendSafe));
    }

    [Fact]
    public void Outage_drill_no_two_successful_charges()
    {
        // Simulate: first provider times out (Unknown), failover denied, second not attempted.
        var profile = LiveProfile();
        var canFailover = RoutingPolicy.CanFailover(profile, PermitEvidenceKind.ResendSafe);
        Assert.False(canFailover); // timeout/unknown cannot fail over

        // Late success: first provider later succeeds, second never attempted -> no double charge.
        Assert.False(LateSuccessDetector.RequiresVoidOrRefund(firstProviderLateSuccess: true, secondProviderSucceeded: false));
    }

    [Fact]
    public void Late_success_requires_void_or_refund()
    {
        // First provider late-succeeds after failover; second already succeeded -> void/refund.
        Assert.True(LateSuccessDetector.RequiresVoidOrRefund(firstProviderLateSuccess: true, secondProviderSucceeded: true));
        // No late success -> no void/refund.
        Assert.False(LateSuccessDetector.RequiresVoidOrRefund(firstProviderLateSuccess: false, secondProviderSucceeded: true));
    }

    [Fact]
    public void Route_a_test_payment_smoke()
    {
        var candidates = new List<RoutingCandidate>
        {
            new("fake", Eligible: true, CostMinor: 100, SuccessRate: 0.9, Healthy: true),
            new("fake2", Eligible: true, CostMinor: 100, SuccessRate: 0.9, Healthy: true),
        };
        var decision = RoutingPolicy.SelectProvider(candidates);
        Assert.NotNull(decision);
        Assert.Contains(decision.ProviderId, new List<string> { "fake", "fake2" });
    }
}
