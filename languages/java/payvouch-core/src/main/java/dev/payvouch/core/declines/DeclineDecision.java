package dev.payvouch.core.declines;

/** A decline classification decision, audited. */
public record DeclineDecision(DeclineClass clazz, boolean mayRetry, String reason, String source) { }
