package dev.payvouch.core.cases;

import java.time.Instant;

/** A timeline entry from receipts. */
public record TimelineEntry(Instant at, String event, String detail) { }
