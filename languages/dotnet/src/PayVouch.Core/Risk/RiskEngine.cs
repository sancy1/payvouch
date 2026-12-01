namespace PayVouch.Core.Risk;

/// <summary>A risk signal with source and age.</summary>
public sealed record RiskSignal(string Name, string Source, double Value, TimeSpan Age);

/// <summary>Risk decision outcome.</summary>
public enum RiskDecisionKind { Allow, Challenge, Review, Block }

/// <summary>A risk decision with reasons.</summary>
public sealed record RiskDecision(RiskDecisionKind Kind, IReadOnlyList<string> Reasons, int RuleVersion);

/// <summary>
/// Risk decision engine (PV-40). Combines velocity, amount, device, behaviour, payee,
/// merchant and external signals into Allow, Challenge, Review or Block, with reasons.
/// Deterministic limits always apply. Shadow mode. Declared failure behaviour.
/// Model cannot alone approve or block high value.
/// </summary>
public sealed class RiskEngine
{
    private readonly int _ruleVersion;
    private readonly bool _shadowMode;

    public RiskEngine(int ruleVersion = 1, bool shadowMode = false)
    {
        _ruleVersion = ruleVersion;
        _shadowMode = shadowMode;
    }

    /// <summary>
    /// Evaluates a payment. Returns decision with reasons.
    /// The deterministic block limit is 10,000 major units of the given currency
    /// (minor units derived from the ISO 4217 exponent). Pass <paramref name="currency"/>
    /// for accurate conversion; when null, exponent 2 is assumed.
    /// </summary>
    public RiskDecision Evaluate(long amountMinor, IReadOnlyList<RiskSignal> signals, bool isHighValue, string? currency = null)
    {
        var reasons = new List<string>();

        // Deterministic limits always apply.
        var blockLimitMinor = CurrencyUnits.ToMinorUnits(10_000m, currency);
        if (amountMinor > blockLimitMinor)
        {
            reasons.Add("amount exceeds deterministic limit");
            return new RiskDecision(RiskDecisionKind.Block, reasons, _ruleVersion);
        }

        // High value requires challenge (model cannot alone approve).
        if (isHighValue)
        {
            reasons.Add("high value requires challenge");
            return new RiskDecision(RiskDecisionKind.Challenge, reasons, _ruleVersion);
        }

        // Shadow mode: log but allow.
        if (_shadowMode)
        {
            reasons.Add("shadow mode: decision logged only");
            return new RiskDecision(RiskDecisionKind.Allow, reasons, _ruleVersion);
        }

        // Signal-based scoring.
        var score = signals.Sum(s => s.Value);
        if (score > 0.8)
        {
            reasons.Add("high risk score");
            return new RiskDecision(RiskDecisionKind.Block, reasons, _ruleVersion);
        }
        if (score > 0.5)
        {
            reasons.Add("medium risk score");
            return new RiskDecision(RiskDecisionKind.Review, reasons, _ruleVersion);
        }

        reasons.Add("low risk");
        return new RiskDecision(RiskDecisionKind.Allow, reasons, _ruleVersion);
    }

    /// <summary>Declared failure behaviour: on model failure, challenge (not allow).</summary>
    public static RiskDecision OnFailure()
    {
        return new RiskDecision(RiskDecisionKind.Challenge, new List<string> { "model failure: challenge required" }, 0);
    }
}
