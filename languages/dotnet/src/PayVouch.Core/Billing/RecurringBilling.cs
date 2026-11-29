namespace PayVouch.Core.Billing;

/// <summary>A recurring billing schedule.</summary>
public sealed record BillingSchedule(
    string ScheduleId,
    string CustomerRef,
    string PayeeRef,
    long AmountMinor,
    string Currency,
    string Frequency, // MONTHLY, WEEKLY, YEARLY
    DateTimeOffset StartDate,
    string? ConsentRef);

/// <summary>A billing invoice.</summary>
public sealed record Invoice(
    string InvoiceId,
    string ScheduleId,
    string Period, // e.g., "2026-11"
    long AmountMinor,
    string Currency,
    string Status); // PENDING, PAID, FAILED

/// <summary>Dunning stage.</summary>
public enum DunningStage { None, Reminder, Retry, Suspend, Cancel }

/// <summary>
/// Recurring billing and dunning (PV-53). Schedules, invoices and merchant-initiated
/// charges with consent records and staged recovery. No new retry path.
/// </summary>
public static class RecurringBilling
{
    /// <summary>Generates operation identity per invoice and period.</summary>
    public static string OperationIdentity(string scheduleId, string period)
    {
        return $"bill_{scheduleId}_{period}";
    }

    /// <summary>Generates invoices for a period.</summary>
    public static Invoice GenerateInvoice(BillingSchedule schedule, string period)
    {
        return new Invoice(
            InvoiceId: OperationIdentity(schedule.ScheduleId, period),
            ScheduleId: schedule.ScheduleId,
            Period: period,
            AmountMinor: schedule.AmountMinor,
            Currency: schedule.Currency,
            Status: "PENDING");
    }

    /// <summary>Determines dunning stage based on failure count.</summary>
    public static DunningStage GetDunningStage(int failureCount)
    {
        return failureCount switch
        {
            0 => DunningStage.None,
            1 => DunningStage.Reminder,
            2 => DunningStage.Retry,
            3 => DunningStage.Suspend,
            _ => DunningStage.Cancel,
        };
    }

    /// <summary>Checks if consent is valid for billing.</summary>
    public static bool HasValidConsent(BillingSchedule schedule, string? consentRef)
    {
        return !string.IsNullOrEmpty(schedule.ConsentRef) && schedule.ConsentRef == consentRef;
    }
}
