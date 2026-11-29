using PayVouch.Core.Policy;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P4.2-S1-U/I/S: policy-as-code and jurisdiction profiles.</summary>
public class PolicyEngineTests
{
    private static JurisdictionProfile NigeriaProfile(int version = 1) => new(
        "NG", version, DateTimeOffset.UtcNow.AddDays(-30),
        new List<PolicyRule>
        {
            new("ng-limit-1", "Max transaction limit", version, DateTimeOffset.UtcNow.AddDays(-30), "counsel", "CBN guidelines", true),
            new("ng-auth-1", "Require 2FA for high value", version, DateTimeOffset.UtcNow.AddDays(-30), "counsel", "CBN guidelines", true),
        });

    [Fact]
    public void Rule_tests()
    {
        var rule = new PolicyRule("r1", "test", 1, DateTimeOffset.UtcNow.AddDays(-1), "reviewer", "source", true);
        Assert.True(PolicyEngine.Evaluate(rule, new PolicyContext(DateTimeOffset.UtcNow)));

        var future = new PolicyRule("r2", "future", 1, DateTimeOffset.UtcNow.AddDays(1), "reviewer", "source", true);
        Assert.False(PolicyEngine.Evaluate(future, new PolicyContext(DateTimeOffset.UtcNow)));

        var disabled = new PolicyRule("r3", "disabled", 1, DateTimeOffset.UtcNow.AddDays(-1), "reviewer", "source", false);
        Assert.False(PolicyEngine.Evaluate(disabled, new PolicyContext(DateTimeOffset.UtcNow)));
    }

    [Fact]
    public void Version_switch()
    {
        var v1 = NigeriaProfile(1);
        var v2 = NigeriaProfile(2);
        var now = DateTimeOffset.UtcNow;
        Assert.True(PolicyEngine.CanRollback(v2, v1, now));
        Assert.False(PolicyEngine.CanRollback(v1, v2, now)); // cannot rollback to newer
    }

    [Fact]
    public void Load_a_profile_smoke()
    {
        var profile = NigeriaProfile();
        var active = PolicyEngine.GetActiveRules(profile, DateTimeOffset.UtcNow);
        Assert.Equal(2, active.Count);
        Assert.All(active, r => Assert.True(r.Enabled));
    }
}
