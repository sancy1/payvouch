namespace PayVouch.Core.Policy;

/// <summary>A versioned policy rule.</summary>
public sealed record PolicyRule(
    string RuleId,
    string Description,
    int Version,
    DateTimeOffset EffectiveFrom,
    string? ReviewedBy,
    string? Source,
    bool Enabled = true);

/// <summary>A jurisdiction profile with versioned rules.</summary>
public sealed record JurisdictionProfile(
    string Jurisdiction,
    int ProfileVersion,
    DateTimeOffset EffectiveFrom,
    IReadOnlyList<PolicyRule> Rules);

/// <summary>
/// Policy-as-code and jurisdiction profiles (PV-43). Expresses limits, authentication,
/// residency, retention and approval rules as versioned, testable policy data.
/// Profiles are examples for counsel, not compliance guarantees.
/// </summary>
public static class PolicyEngine
{
    /// <summary>Evaluates a rule against a context. Returns true if rule applies.</summary>
    public static bool Evaluate(PolicyRule rule, PolicyContext context)
    {
        if (!rule.Enabled) return false;
        if (rule.EffectiveFrom > context.Now) return false; // not yet effective
        return true;
    }

    /// <summary>Gets active rules for a jurisdiction at a given time.</summary>
    public static IReadOnlyList<PolicyRule> GetActiveRules(JurisdictionProfile profile, DateTimeOffset now)
    {
        return profile.Rules.Where(r => Evaluate(r, new PolicyContext(now))).ToList();
    }

    /// <summary>Checks if a policy change can be rolled back (version switch).</summary>
    public static bool CanRollback(JurisdictionProfile current, JurisdictionProfile previous, DateTimeOffset now)
    {
        return previous.ProfileVersion < current.ProfileVersion && previous.EffectiveFrom <= now;
    }
}

/// <summary>Policy evaluation context.</summary>
public sealed record PolicyContext(DateTimeOffset Now);
