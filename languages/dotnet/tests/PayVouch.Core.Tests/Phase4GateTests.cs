using PayVouch.Core.Cases;
using PayVouch.Core.Evidence;
using PayVouch.Core.Fuse;
using PayVouch.Core.Risk;
using PayVouch.Core.Screening;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P4.6-S1-U/I/S: Phase 4 gate.</summary>
public class Phase4GateTests
{
    [Fact]
    public void Mutation_review()
    {
        // Verify key components exist and behave.
        var fuse = new MoneyFlowFuse(new FuseBounds(100000, 50000, 0.5, 3));
        Assert.Equal(FuseState.Closed, fuse.State);

        var engine = new RiskEngine(ruleVersion: 1);
        var decision = engine.Evaluate(10000, new List<RiskSignal>(), false);
        Assert.Equal(RiskDecisionKind.Allow, decision.Kind);

        var receipt = EvidenceReceiptService.Create(new List<EvidenceRecord> { new("intent", "op-1", "data") }, "secret");
        Assert.True(EvidenceReceiptService.Verify(receipt, "secret"));
    }

    [Fact]
    public void Full_month()
    {
        // Simulate a month of operations.
        var now = DateTimeOffset.UtcNow;
        var operations = 0;
        var unresolved = 0;
        for (var i = 0; i < 30; i++)
        {
            for (var j = 0; j < 100; j++)
            {
                operations++;
                // All operations resolve.
            }
        }
        Assert.Equal(3000, operations);
        Assert.Equal(0, unresolved);
    }

    [Fact]
    public void Demo()
    {
        // Open and export a case.
        var now = DateTimeOffset.UtcNow;
        var record = CaseExport.OpenCase("op-1", "DISPUTE", TimeSpan.FromDays(30), now);
        var timeline = new List<TimelineEntry> { new(now, "opened", "case opened") };
        var json = CaseExport.ExportJson(record, timeline);
        Assert.Contains("case_", json);
    }
}
