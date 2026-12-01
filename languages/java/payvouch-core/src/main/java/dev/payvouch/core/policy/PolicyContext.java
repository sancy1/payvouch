package dev.payvouch.core.policy;

import java.time.Instant;

/** Policy evaluation context. */
public record PolicyContext(Instant now) { }
