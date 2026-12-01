package dev.payvouch.core.reconciliation;

/** A classified reconciliation break with owner and age. */
public record ReconBreak(
        String classification,
        String owner,
        int ageDays,
        String reference,
        Long amountMinor,
        String currency,
        String evidence) { }
