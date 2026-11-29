using PayVouch.Core.Permits;
using PayVouch.Core.Providers;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.3-S1-U/I/S: provider behaviour contract and drift sentinel.</summary>
public class ProfileRegistryTests
{
    private static ProviderProfile MakeProfile(bool safeForRetry = true, bool safeForFailover = true, DateTimeOffset? expiresAt = null, bool drifted = false)
    {
        var facts = new Dictionary<string, ProfileFact>
        {
            ["not_found_conclusive"] = new("yes", ProfileFactStatus.Documented, new List<string> { "doc" }),
            ["concurrent_same_reference"] = new("safe", ProfileFactStatus.Documented, new List<string> { "doc" }),
        };
        return new ProviderProfile("fake", 1, safeForRetry, safeForFailover, facts,
            ReviewedAt: DateTimeOffset.UtcNow.AddDays(-1), ExpiresAt: expiresAt, Drifted: drifted);
    }

    [Fact]
    public void Expiry_rules()
    {
        var now = DateTimeOffset.UtcNow;
        var live = MakeProfile();
        Assert.Equal(ProfileLiveStatus.Live, ProfileRegistry.GetLiveStatus(live, now));
        Assert.True(ProfileRegistry.IsLive(live, now));

        var expired = MakeProfile(expiresAt: now.AddDays(-1));
        Assert.Equal(ProfileLiveStatus.Expired, ProfileRegistry.GetLiveStatus(expired, now));
        Assert.False(ProfileRegistry.IsLive(expired, now));

        var drifted = MakeProfile(drifted: true);
        Assert.Equal(ProfileLiveStatus.Drifted, ProfileRegistry.GetLiveStatus(drifted, now));
        Assert.False(ProfileRegistry.IsLive(drifted, now));

        Assert.Equal(ProfileLiveStatus.Unverified, ProfileRegistry.GetLiveStatus(null, now));
    }

    [Fact]
    public void Expired_profile_blocks_permits()
    {
        var now = DateTimeOffset.UtcNow;
        var expired = MakeProfile(expiresAt: now.AddDays(-1));
        Assert.False(PermitPolicy.CanIssue(expired, PermitEvidenceKind.ConfirmedRejection));

        var live = MakeProfile();
        Assert.True(PermitPolicy.CanIssue(live, PermitEvidenceKind.ConfirmedRejection));
    }

    [Fact]
    public void Drift_injection_tightens_policy_and_blocks_permits()
    {
        var profile = MakeProfile();
        // Probe observes a different value for not_found_conclusive.
        var observed = new Dictionary<string, string> { ["not_found_conclusive"] = "no" };
        var tightened = DriftSentinel.ApplyProbe(profile, observed);

        // Drift detected: fact downgraded, safe flags cleared, version bumped.
        Assert.Equal(ProfileFactStatus.Unverified, tightened.Facts["not_found_conclusive"].Status);
        Assert.False(tightened.SafeForRetry);
        Assert.False(tightened.SafeForFailover);
        Assert.Equal(2, tightened.ProfileVersion);
        Assert.True(tightened.Drifted);

        // Permits blocked: drifted profile is not live.
        Assert.False(PermitPolicy.CanIssue(tightened, PermitEvidenceKind.ConclusiveAbsence));
        Assert.False(PermitPolicy.CanIssue(tightened, PermitEvidenceKind.ConfirmedRejection));
    }

    [Fact]
    public void Probe_never_loosens()
    {
        var profile = MakeProfile(safeForRetry: false, safeForFailover: false);
        // Probe observes matching values: no change.
        var observed = new Dictionary<string, string>
        {
            ["not_found_conclusive"] = "yes",
            ["concurrent_same_reference"] = "safe",
        };
        var result = DriftSentinel.ApplyProbe(profile, observed);
        Assert.False(result.SafeForRetry); // still false: never loosened
        Assert.False(result.SafeForFailover);
        Assert.Equal(ProfileFactStatus.Documented, result.Facts["not_found_conclusive"].Status);
    }

    [Fact]
    public void Run_probes_smoke()
    {
        var profile = MakeProfile();
        // Simulate a scheduled probe run against the fake provider.
        var observed = new Dictionary<string, string>
        {
            ["not_found_conclusive"] = "yes",
            ["concurrent_same_reference"] = "safe",
        };
        var result = DriftSentinel.ApplyProbe(profile, observed);
        Assert.True(ProfileRegistry.IsLive(result, DateTimeOffset.UtcNow));
        Assert.True(PermitPolicy.CanIssue(result, PermitEvidenceKind.ConclusiveAbsence));
    }
}
