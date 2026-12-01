package dev.payvouch.core.budget;

/** Budget state for a mandate. */
public record BudgetState(
        String mandateId,
        long reservedMinor,
        long spentMinor,
        long unresolvedMinor,
        long limitMinor) { }
