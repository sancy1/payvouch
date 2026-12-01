package dev.payvouch.core.recovery;

/** Restore result. */
public record RestoreResult(boolean success, String error, boolean invariantsPassed, boolean reconciliationPassed) { }
