using PayVouch.Core.Mandates;

namespace PayVouch.Core.Budget;

/// <summary>Budget state for a mandate.</summary>
public sealed record BudgetState(
    string MandateId,
    long ReservedMinor,
    long SpentMinor,
    long UnresolvedMinor,
    long LimitMinor);

/// <summary>
/// Uncertainty-aware spending budget (IN-06). Mandate and risk budgets that count
/// reserved, spent and unresolved money, so an Unknown payment keeps consuming the
/// limit until proven failed. Unknown consumes budget.
/// </summary>
public sealed class UncertaintyBudget
{
    private readonly Dictionary<string, BudgetState> _budgets = new();

    /// <summary>Binds a budget to a mandate.</summary>
    public void BindBudget(string mandateId, long limitMinor)
    {
        _budgets[mandateId] = new BudgetState(mandateId, 0, 0, 0, limitMinor);
    }

    /// <summary>Reserves budget for a payment.</summary>
    public bool Reserve(string mandateId, long amountMinor)
    {
        if (amountMinor <= 0) return false;
        if (!_budgets.TryGetValue(mandateId, out var state)) return false;
        if (state.ReservedMinor + state.SpentMinor + state.UnresolvedMinor + amountMinor > state.LimitMinor) return false;
        _budgets[mandateId] = state with { ReservedMinor = state.ReservedMinor + amountMinor };
        return true;
    }

    /// <summary>Marks a payment as spent (confirmed).</summary>
    public void MarkSpent(string mandateId, long amountMinor)
    {
        if (!_budgets.TryGetValue(mandateId, out var state)) return;
        _budgets[mandateId] = state with { ReservedMinor = state.ReservedMinor - amountMinor, SpentMinor = state.SpentMinor + amountMinor };
    }

    /// <summary>Marks a payment as unresolved (Unknown). Consumes budget.</summary>
    public void MarkUnresolved(string mandateId, long amountMinor)
    {
        if (!_budgets.TryGetValue(mandateId, out var state)) return;
        _budgets[mandateId] = state with { ReservedMinor = state.ReservedMinor - amountMinor, UnresolvedMinor = state.UnresolvedMinor + amountMinor };
    }

    /// <summary>Marks a payment as failed (proven). Releases budget.</summary>
    public void MarkFailed(string mandateId, long amountMinor)
    {
        if (!_budgets.TryGetValue(mandateId, out var state)) return;
        _budgets[mandateId] = state with { UnresolvedMinor = state.UnresolvedMinor - amountMinor };
    }

    /// <summary>Gets the current budget state.</summary>
    public BudgetState? GetState(string mandateId) => _budgets.TryGetValue(mandateId, out var state) ? state : null;

    /// <summary>Checks if a payment can proceed under mandate and budget.</summary>
    public bool CanProceed(Mandate mandate, MandateRequest request, long periodTotalMinor)
    {
        if (!MandateService.IsWithinLimits(mandate, request, periodTotalMinor)) return false;
        if (!_budgets.TryGetValue(mandate.MandateId, out var state)) return false;
        var total = state.ReservedMinor + state.SpentMinor + state.UnresolvedMinor;
        return total + request.AmountMinor <= state.LimitMinor;
    }
}
