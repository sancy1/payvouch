using PayVouch.Core.Budget;
using PayVouch.Core.Mandates;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P5.3-S2-U/I/S: uncertainty-aware budget, complete.</summary>
public class UncertaintyBudgetTests
{
    private static Mandate Mandate() => new(
        "mandate-1", "principal-1", "agent-1",
        MaxPerPaymentMinor: 10000,
        MaxPerPeriodMinor: 50000,
        AllowedPayee: null,
        AllowedCategory: null,
        ExpiresAt: DateTimeOffset.UtcNow.AddDays(30),
        DeviceId: null,
        ApprovalThresholdMinor: 5000);

    [Fact]
    public void Properties()
    {
        var budget = new UncertaintyBudget();
        budget.BindBudget("mandate-1", 50000);

        // Reserve.
        Assert.True(budget.Reserve("mandate-1", 10000));
        var state = budget.GetState("mandate-1")!;
        Assert.Equal(10000, state.ReservedMinor);

        // Mark spent.
        budget.MarkSpent("mandate-1", 10000);
        state = budget.GetState("mandate-1")!;
        Assert.Equal(0, state.ReservedMinor);
        Assert.Equal(10000, state.SpentMinor);

        // Mark unresolved (Unknown consumes budget).
        budget.Reserve("mandate-1", 10000);
        budget.MarkUnresolved("mandate-1", 10000);
        state = budget.GetState("mandate-1")!;
        Assert.Equal(10000, state.UnresolvedMinor);

        // Mark failed (releases budget).
        budget.MarkFailed("mandate-1", 10000);
        state = budget.GetState("mandate-1")!;
        Assert.Equal(0, state.UnresolvedMinor);
    }

    [Fact]
    public void Mandate_plus_budget()
    {
        var budget = new UncertaintyBudget();
        budget.BindBudget("mandate-1", 50000);
        var mandate = Mandate();
        var now = DateTimeOffset.UtcNow;

        var request = new MandateRequest("mandate-1", 10000, "payee-1", null, null, now);
        Assert.True(budget.CanProceed(mandate, request, 0));

        // Reserve and mark unresolved.
        budget.Reserve("mandate-1", 10000);
        budget.MarkUnresolved("mandate-1", 10000);

        // Another request: budget consumed by unresolved.
        var request2 = new MandateRequest("mandate-1", 45000, "payee-1", null, null, now);
        Assert.False(budget.CanProceed(mandate, request2, 0)); // 10000 unresolved + 45000 > 50000
    }

    [Fact]
    public void Exhaust_a_mandate_smoke()
    {
        var budget = new UncertaintyBudget();
        budget.BindBudget("mandate-1", 30000);
        var mandate = Mandate();
        var now = DateTimeOffset.UtcNow;

        // Exhaust budget with unresolved payments.
        for (var i = 0; i < 3; i++)
        {
            var request = new MandateRequest("mandate-1", 10000, "payee-1", null, null, now);
            Assert.True(budget.CanProceed(mandate, request, 0));
            budget.Reserve("mandate-1", 10000);
            budget.MarkUnresolved("mandate-1", 10000);
        }

        // Budget exhausted.
        var request4 = new MandateRequest("mandate-1", 10000, "payee-1", null, null, now);
        Assert.False(budget.CanProceed(mandate, request4, 0));
    }
}
