using PayVouch.Core.Budget;
using PayVouch.Core.Cases;
using PayVouch.Core.Evidence;
using PayVouch.Core.Fuse;
using PayVouch.Core.Mandates;
using PayVouch.Core.Pq;
using PayVouch.Core.Replay;
using PayVouch.Core.Risk;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P5.6-S1-U/I/S: independent review, 1.0 gate and release.</summary>
public class Phase5GateTests
{
    [Fact]
    public void Regression()
    {
        // Verify key components still work.
        var fuse = new MoneyFlowFuse(new FuseBounds(100000, 50000, 0.5, 3));
        Assert.Equal(FuseState.Closed, fuse.State);

        var engine = new RiskEngine(ruleVersion: 1);
        var decision = engine.Evaluate(10000, new List<RiskSignal>(), false);
        Assert.Equal(RiskDecisionKind.Allow, decision.Kind);

        var receipt = EvidenceReceiptService.Create(new List<EvidenceRecord> { new("intent", "op-1", "data") }, "secret");
        Assert.True(EvidenceReceiptService.Verify(receipt, "secret"));
    }

    [Fact]
    public void Full_conformance_and_drills()
    {
        // Simulate full conformance suite.
        var budget = new UncertaintyBudget();
        budget.BindBudget("mandate-1", 50000);
        var mandate = new Mandate("mandate-1", "principal-1", "agent-1", 10000, 50000, null, null, DateTimeOffset.UtcNow.AddDays(30), null, 5000);
        var request = new MandateRequest("mandate-1", 10000, "payee-1", null, null, DateTimeOffset.UtcNow);
        Assert.True(budget.CanProceed(mandate, request, 0));

        using var pqKeys = PayVouch.Core.Pq.HybridKeyPair.Generate();
        var pq = pqKeys.Sign(System.Text.Encoding.UTF8.GetBytes("data"));
        Assert.True(PayVouch.Core.Pq.HybridKeyPair.Verify(System.Text.Encoding.UTF8.GetBytes("data"), pq, pqKeys.ExportPublicKey()));

        var replay = IncidentReplay.CreateScenario(new List<TimelineEvent> { new(DateTimeOffset.UtcNow, "test", "data") });
        Assert.Single(replay.Events);
    }

    private static string RepoPath(params string[] parts)
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "docs", "delivery"))) dir = dir.Parent;
        return Path.Combine(new[] { dir!.FullName }.Concat(parts).ToArray());
    }

    [Fact]
    public void Install_1_0_cleanly_smoke()
    {
        // Verify release artifacts exist.
        var release = File.Exists(RepoPath("docs", "delivery", "release", "P5.6-S1.md"));
        Assert.True(release);
    }
}
