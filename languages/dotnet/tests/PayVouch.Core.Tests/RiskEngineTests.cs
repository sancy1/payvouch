using PayVouch.Core.Risk;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P4.2-S2-U/I/S: risk decision engine.</summary>
public class RiskEngineTests
{
    [Fact]
    public void Decision_tables()
    {
        var engine = new RiskEngine(ruleVersion: 1);
        var now = DateTimeOffset.UtcNow;

        // Low risk: allow.
        var low = engine.Evaluate(10000, new List<RiskSignal>(), false);
        Assert.Equal(RiskDecisionKind.Allow, low.Kind);

        // High value: challenge.
        var high = engine.Evaluate(10000, new List<RiskSignal>(), true);
        Assert.Equal(RiskDecisionKind.Challenge, high.Kind);

        // Deterministic limit: block.
        var over = engine.Evaluate(2000000, new List<RiskSignal>(), false);
        Assert.Equal(RiskDecisionKind.Block, over.Kind);

        // High score: block.
        var signals = new List<RiskSignal> { new("velocity", "internal", 0.9, TimeSpan.Zero) };
        var scored = engine.Evaluate(10000, signals, false);
        Assert.Equal(RiskDecisionKind.Block, scored.Kind);
    }

    [Fact]
    public void Model_outage()
    {
        // Declared failure behaviour: challenge, not allow.
        var failure = RiskEngine.OnFailure();
        Assert.Equal(RiskDecisionKind.Challenge, failure.Kind);
    }

    [Fact]
    public void Shadow_mode()
    {
        var engine = new RiskEngine(ruleVersion: 1, shadowMode: true);
        var decision = engine.Evaluate(10000, new List<RiskSignal>(), false);
        Assert.Equal(RiskDecisionKind.Allow, decision.Kind);
        Assert.Contains("shadow mode", decision.Reasons[0]);
    }

    [Fact]
    public void Score_a_payment_smoke()
    {
        var engine = new RiskEngine(ruleVersion: 1);
        var signals = new List<RiskSignal>
        {
            new("velocity", "internal", 0.4, TimeSpan.Zero),
            new("device", "internal", 0.2, TimeSpan.Zero),
        };
        var decision = engine.Evaluate(50000, signals, false);
        Assert.Equal(RiskDecisionKind.Review, decision.Kind);
        Assert.Equal(1, decision.RuleVersion);
    }
}
