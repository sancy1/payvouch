package dev.payvouch.core.stablecoin;

import java.time.Instant;

/** A status feed. Status: ACTIVE, PAUSED, DEPEGGED. */
public record StatusFeed(String asset, String status, Instant timestamp) { }
