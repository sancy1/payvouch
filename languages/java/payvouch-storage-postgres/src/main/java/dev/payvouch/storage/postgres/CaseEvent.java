package dev.payvouch.storage.postgres;

import java.time.Instant;

/** A case timeline event. */
public record CaseEvent(long seq, String eventType, String detail, Instant occurredAt) { }
