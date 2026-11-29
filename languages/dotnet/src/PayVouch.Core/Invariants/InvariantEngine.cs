using PayVouch.Core.Storage;

namespace PayVouch.Core.Invariants;

/// <summary>A financial invariant rule. Returns violations; empty means the rule holds.</summary>
public interface IInvariantRule
{
    string Name { get; }
    string Severity { get; }
    Task<IReadOnlyList<InvariantViolation>> CheckAsync(TenantContext tenant, CancellationToken cancellationToken = default);
}

public sealed record InvariantViolation(string Rule, string Severity, string Subject, string Detail);

/// <summary>Rule registry. Synchronous rules run before commit; scheduled rules run continuously.</summary>
public sealed class InvariantEngine
{
    private readonly List<IInvariantRule> _rules = new();

    public void Register(IInvariantRule rule) => _rules.Add(rule);
    public IReadOnlyList<IInvariantRule> Rules => _rules;

    public async Task<IReadOnlyList<InvariantViolation>> CheckAllAsync(TenantContext tenant, CancellationToken cancellationToken = default)
    {
        var violations = new List<InvariantViolation>();
        foreach (var rule in _rules)
            violations.AddRange(await rule.CheckAsync(tenant, cancellationToken).ConfigureAwait(false));
        return violations;
    }
}
