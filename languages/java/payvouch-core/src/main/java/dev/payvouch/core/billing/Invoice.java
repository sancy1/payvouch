package dev.payvouch.core.billing;

/** A billing invoice. */
public record Invoice(
        String invoiceId,
        String scheduleId,
        String period, // e.g., "2026-11"
        long amountMinor,
        String currency,
        String status) { } // PENDING, PAID, FAILED
