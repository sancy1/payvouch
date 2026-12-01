package dev.payvouch.core.billing;

import java.time.Instant;

/** A recurring billing schedule. */
public record BillingSchedule(
        String scheduleId,
        String customerRef,
        String payeeRef,
        long amountMinor,
        String currency,
        String frequency, // MONTHLY, WEEKLY, YEARLY
        Instant startDate,
        String consentRef) { }
