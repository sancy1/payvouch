package dev.payvouch.core.budget;

import dev.payvouch.core.mandates.Mandate;
import dev.payvouch.core.mandates.MandateRequest;
import dev.payvouch.core.mandates.MandateService;
import java.util.HashMap;
import java.util.Map;

/**
 * Uncertainty-aware spending budget (IN-06). Mandate and risk budgets that count
 * reserved, spent and unresolved money, so an Unknown payment keeps consuming the
 * limit until proven failed. Unknown consumes budget.
 */
public final class UncertaintyBudget {
    private final Map<String, BudgetState> budgets = new HashMap<>();

    /** Binds a budget to a mandate. */
    public void bindBudget(String mandateId, long limitMinor) {
        budgets.put(mandateId, new BudgetState(mandateId, 0, 0, 0, limitMinor));
    }

    /** Reserves budget for a payment. */
    public boolean reserve(String mandateId, long amountMinor) {
        BudgetState state = budgets.get(mandateId);
        if (state == null) return false;
        if (state.reservedMinor() + state.spentMinor() + state.unresolvedMinor() + amountMinor > state.limitMinor())
            return false;
        budgets.put(mandateId, new BudgetState(mandateId,
                state.reservedMinor() + amountMinor, state.spentMinor(), state.unresolvedMinor(), state.limitMinor()));
        return true;
    }

    /** Marks a payment as spent (confirmed). */
    public void markSpent(String mandateId, long amountMinor) {
        BudgetState state = budgets.get(mandateId);
        if (state == null) return;
        budgets.put(mandateId, new BudgetState(mandateId,
                state.reservedMinor() - amountMinor, state.spentMinor() + amountMinor,
                state.unresolvedMinor(), state.limitMinor()));
    }

    /** Marks a payment as unresolved (Unknown). Consumes budget. */
    public void markUnresolved(String mandateId, long amountMinor) {
        BudgetState state = budgets.get(mandateId);
        if (state == null) return;
        budgets.put(mandateId, new BudgetState(mandateId,
                state.reservedMinor() - amountMinor, state.spentMinor(),
                state.unresolvedMinor() + amountMinor, state.limitMinor()));
    }

    /** Marks a payment as failed (proven). Releases budget. */
    public void markFailed(String mandateId, long amountMinor) {
        BudgetState state = budgets.get(mandateId);
        if (state == null) return;
        budgets.put(mandateId, new BudgetState(mandateId,
                state.reservedMinor(), state.spentMinor(),
                state.unresolvedMinor() - amountMinor, state.limitMinor()));
    }

    /** Gets the current budget state. */
    public BudgetState getState(String mandateId) {
        return budgets.get(mandateId);
    }

    /** Checks if a payment can proceed under mandate and budget. */
    public boolean canProceed(Mandate mandate, MandateRequest request, long periodTotalMinor) {
        if (!MandateService.isWithinLimits(mandate, request, periodTotalMinor)) return false;
        BudgetState state = budgets.get(mandate.mandateId());
        if (state == null) return false;
        long total = state.reservedMinor() + state.spentMinor() + state.unresolvedMinor();
        return total + request.amountMinor() <= state.limitMinor();
    }
}
