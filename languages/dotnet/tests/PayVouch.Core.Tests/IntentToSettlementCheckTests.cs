using PayVouch.Core.Conformance;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P4.4-S2-U/I/S: intent-to-settlement check.</summary>
public class IntentToSettlementCheckTests
{
    [Fact]
    public void Difference_rules()
    {
        // No difference: pass.
        var pass = IntentToSettlementCheck.Check(CheckStage.Acceptance, "10000", "NGN", "10000", "NGN", new List<ExpectedDifference>());
        Assert.True(pass.Passed);

        // Undeclared difference: fail + case.
        var fail = IntentToSettlementCheck.Check(CheckStage.Acceptance, "10000", "NGN", "9999", "NGN", new List<ExpectedDifference>());
        Assert.False(fail.Passed);
        Assert.NotNull(fail.CaseId);

        // Declared difference: pass.
        var declared = new List<ExpectedDifference> { new("amount", "9999", "provider fee") };
        var pass2 = IntentToSettlementCheck.Check(CheckStage.Acceptance, "10000", "NGN", "9999", "NGN", declared);
        Assert.True(pass2.Passed);
    }

    [Fact]
    public void Three_stage_injection()
    {
        // Inject at acceptance.
        var acceptance = IntentToSettlementCheck.Check(CheckStage.Acceptance, "10000", "NGN", "9999", "NGN", new List<ExpectedDifference>());
        Assert.False(acceptance.Passed);

        // Inject at webhook.
        var webhook = IntentToSettlementCheck.Check(CheckStage.Webhook, "10000", "NGN", "9999", "NGN", new List<ExpectedDifference>());
        Assert.False(webhook.Passed);

        // Inject at reconciliation.
        var recon = IntentToSettlementCheck.Check(CheckStage.Reconciliation, "10000", "NGN", "9999", "NGN", new List<ExpectedDifference>());
        Assert.False(recon.Passed);
    }

    [Fact]
    public void Show_one_caught_drift_smoke()
    {
        var result = IntentToSettlementCheck.Check(CheckStage.Reconciliation, "10000", "NGN", "10001", "NGN", new List<ExpectedDifference>());
        Assert.False(result.Passed);
        Assert.Contains("amount mismatch", result.Difference);
    }
}
