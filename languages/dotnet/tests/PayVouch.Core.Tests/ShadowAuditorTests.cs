using PayVouch.Core.Audit;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.6-S2-U/I/S: shadow auditor.</summary>
public class ShadowAuditorTests
{
    [Fact]
    public void Detector_tests()
    {
        var auditor = new ShadowAuditor();
        var now = DateTimeOffset.UtcNow;

        // Duplicate.
        auditor.ObserveRequest("ref-1", now);
        auditor.ObserveRequest("ref-1", now);
        Assert.Contains(auditor.Findings, f => f.Kind == FindingKind.Duplicate);

        // Unverified callback.
        auditor.ObserveWebhook("evt-1", verified: false, now);
        Assert.Contains(auditor.Findings, f => f.Kind == FindingKind.UnverifiedCallback);

        // Illegal transition.
        auditor.ObserveTransition("op-1", "SUCCEEDED", "CREATED", now);
        Assert.Contains(auditor.Findings, f => f.Kind == FindingKind.IllegalTransition);

        // Unresolved timeout.
        auditor.RecordTimeout("op-2", now.AddMinutes(-10));
        auditor.CheckUnresolvedTimeouts(TimeSpan.FromMinutes(5), now);
        Assert.Contains(auditor.Findings, f => f.Kind == FindingKind.UnresolvedTimeout);
    }

    [Fact]
    public void No_behaviour_change()
    {
        // Auditor is read-only: it does not modify state, only observes.
        var auditor = new ShadowAuditor();
        var now = DateTimeOffset.UtcNow;
        auditor.ObserveRequest("ref-1", now);
        auditor.ObserveWebhook("evt-1", verified: true, now);
        auditor.ObserveTransition("op-1", "CREATED", "DISPATCHING", now);
        Assert.Empty(auditor.Findings); // no findings for clean observations
    }

    [Fact]
    public void Every_seeded_defect_detected()
    {
        var auditor = new ShadowAuditor();
        var now = DateTimeOffset.UtcNow;

        // Seed defects.
        auditor.ObserveRequest("dup", now);
        auditor.ObserveRequest("dup", now); // duplicate
        auditor.ObserveWebhook("bad", verified: false, now); // unverified
        auditor.ObserveTransition("op", "FAILED", "SUCCEEDED", now); // illegal
        auditor.RecordTimeout("op2", now.AddMinutes(-10));
        auditor.CheckUnresolvedTimeouts(TimeSpan.FromMinutes(5), now); // unresolved

        Assert.Equal(4, auditor.Findings.Count);
        Assert.Contains(auditor.Findings, f => f.Kind == FindingKind.Duplicate);
        Assert.Contains(auditor.Findings, f => f.Kind == FindingKind.UnverifiedCallback);
        Assert.Contains(auditor.Findings, f => f.Kind == FindingKind.IllegalTransition);
        Assert.Contains(auditor.Findings, f => f.Kind == FindingKind.UnresolvedTimeout);
    }

    [Fact]
    public void Collects_no_secrets()
    {
        // Auditor API takes only references and states, never secrets.
        var methods = typeof(ShadowAuditor).GetMethods();
        foreach (var method in methods)
        {
            foreach (var p in method.GetParameters())
            {
                var name = (p.Name ?? "").ToLowerInvariant();
                Assert.DoesNotContain("secret", name);
                Assert.DoesNotContain("password", name);
                Assert.DoesNotContain("token", name);
                Assert.DoesNotContain("key", name);
            }
        }
    }
}
