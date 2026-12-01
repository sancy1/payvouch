package dev.payvouch.core.invariants;

/** A single invariant violation. */
public record InvariantViolation(String rule, String severity, String subject, String detail) { }
