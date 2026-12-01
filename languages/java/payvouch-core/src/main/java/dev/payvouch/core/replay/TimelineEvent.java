package dev.payvouch.core.replay;

import java.time.Instant;

/** A timeline event for replay. */
public record TimelineEvent(Instant at, String type, String data) { }
