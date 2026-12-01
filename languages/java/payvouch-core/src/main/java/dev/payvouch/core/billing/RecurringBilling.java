package dev.payvouch.core.billing;

/**
 * Recurring billing and dunning (PV-53). Schedules, invoices and merchant-initiated
 * charges with consent records and staged recovery. No new retry path.
 */
public final class RecurringBilling {
    private RecurringBilling() { }

    /** Generates operation identity per invoice and period. */
    public static String operationIdentity(String scheduleId, String period) {
        return "bill_" + scheduleId + "_" + period;
    }

    /** Generates invoices for a period. */
    public static Invoice generateInvoice(BillingSchedule schedule, String period) {
        return new Invoice(
                operationIdentity(schedule.scheduleId(), period),
                schedule.scheduleId(),
                period,
                schedule.amountMinor(),
                schedule.currency(),
                "PENDING");
    }

    /** Determines dunning stage based on failure count. */
    public static DunningStage getDunningStage(int failureCount) {
        return switch (failureCount) {
            case 0 -> DunningStage.NONE;
            case 1 -> DunningStage.REMINDER;
            case 2 -> DunningStage.RETRY;
            case 3 -> DunningStage.SUSPEND;
            default -> DunningStage.CANCEL;
        };
    }

    /** Checks if consent is valid for billing. */
    public static boolean hasValidConsent(BillingSchedule schedule, String consentRef) {
        return schedule.consentRef() != null && schedule.consentRef().equals(consentRef);
    }
}
