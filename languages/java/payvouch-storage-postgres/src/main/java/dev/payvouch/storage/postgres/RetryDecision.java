package dev.payvouch.storage.postgres;

import dev.payvouch.core.declines.DeclineDecision;

/** Result of a retry-budget decision. */
public record RetryDecision(boolean mayRetry, DeclineDecision classification, String reason) { }
