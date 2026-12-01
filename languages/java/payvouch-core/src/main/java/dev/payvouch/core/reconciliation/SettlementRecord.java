package dev.payvouch.core.reconciliation;

import java.time.LocalDate;

/** A settlement record from a provider or bank statement. */
public record SettlementRecord(
        String reference,
        long amountMinor,
        String currency,
        LocalDate date,
        String source) { }
