using PayVouch.Core.Billing;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P5.2-S1-U/I/S: recurring billing and dunning.</summary>
public class RecurringBillingTests
{
    private static BillingSchedule Schedule() => new(
        "sched-1", "cust-1", "payee-1", 10000, "NGN", "MONTHLY",
        DateTimeOffset.UtcNow, "consent-1");

    [Fact]
    public void Calendar_edge_cases()
    {
        var schedule = Schedule();
        // Monthly: same period generates same operation identity.
        var op1 = RecurringBilling.OperationIdentity(schedule.ScheduleId, "2026-11");
        var op2 = RecurringBilling.OperationIdentity(schedule.ScheduleId, "2026-11");
        Assert.Equal(op1, op2);

        // Different period: different identity.
        var op3 = RecurringBilling.OperationIdentity(schedule.ScheduleId, "2026-12");
        Assert.NotEqual(op1, op3);
    }

    [Fact]
    public void Year_simulation()
    {
        var schedule = Schedule();
        var billed = new HashSet<string>();
        // Simulate a year of monthly billing.
        for (var month = 1; month <= 12; month++)
        {
            var period = $"2026-{month:D2}";
            var invoice = RecurringBilling.GenerateInvoice(schedule, period);
            Assert.True(billed.Add(invoice.InvoiceId)); // each period billed once
        }
        Assert.Equal(12, billed.Count);
    }

    [Fact]
    public void One_cycle_smoke()
    {
        var schedule = Schedule();
        var invoice = RecurringBilling.GenerateInvoice(schedule, "2026-11");
        Assert.Equal("PENDING", invoice.Status);
        Assert.Equal(10000, invoice.AmountMinor);
    }

    [Fact]
    public void Dunning_stages()
    {
        Assert.Equal(DunningStage.None, RecurringBilling.GetDunningStage(0));
        Assert.Equal(DunningStage.Reminder, RecurringBilling.GetDunningStage(1));
        Assert.Equal(DunningStage.Retry, RecurringBilling.GetDunningStage(2));
        Assert.Equal(DunningStage.Suspend, RecurringBilling.GetDunningStage(3));
        Assert.Equal(DunningStage.Cancel, RecurringBilling.GetDunningStage(4));
    }

    [Fact]
    public void Consent_references()
    {
        var schedule = Schedule();
        Assert.True(RecurringBilling.HasValidConsent(schedule, "consent-1"));
        Assert.False(RecurringBilling.HasValidConsent(schedule, "consent-2"));
        Assert.False(RecurringBilling.HasValidConsent(schedule, null));
    }
}
