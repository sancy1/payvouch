package dev.payvouch.core.intents;

/** Per-intent caps. canonVersion 1 supports maxCaptures only. */
public record IntentLimits(Integer maxCaptures) { }
