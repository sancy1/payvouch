namespace PayVouch.Core.Conformance;

/// <summary>Declared expected difference.</summary>
public sealed record ExpectedDifference(string Field, string ExpectedValue, string Reason);

/// <summary>Settlement stage.</summary>
public enum CheckStage { Acceptance, Webhook, Reconciliation }

/// <summary>A conformance check result.</summary>
public sealed record ConformanceResult(bool Passed, string? Difference, CheckStage Stage, string? CaseId);

/// <summary>
/// Intent-to-settlement check (IN-04). Compares what was approved with what the provider
/// accepted, what the webhook reported and what finally settled. Never auto-accepts
/// an undeclared difference.
/// </summary>
public static class IntentToSettlementCheck
{
    /// <summary>Runs the check at a stage. Returns result; undeclared differences hold and open case.</summary>
    public static ConformanceResult Check(
        CheckStage stage,
        string approvedAmount,
        string approvedCurrency,
        string observedAmount,
        string observedCurrency,
        IReadOnlyList<ExpectedDifference> expectedDifferences)
    {
        // Check amount.
        if (!string.Equals(approvedAmount, observedAmount, StringComparison.Ordinal))
        {
            var declared = expectedDifferences.Any(d => d.Field == "amount" && d.ExpectedValue == observedAmount);
            if (!declared)
                return new ConformanceResult(false, $"amount mismatch: approved={approvedAmount}, observed={observedAmount}", stage, "case_" + Guid.NewGuid().ToString("N"));
        }

        // Check currency.
        if (!string.Equals(approvedCurrency, observedCurrency, StringComparison.Ordinal))
        {
            var declared = expectedDifferences.Any(d => d.Field == "currency" && d.ExpectedValue == observedCurrency);
            if (!declared)
                return new ConformanceResult(false, $"currency mismatch: approved={approvedCurrency}, observed={observedCurrency}", stage, "case_" + Guid.NewGuid().ToString("N"));
        }

        return new ConformanceResult(true, null, stage, null);
    }
}
