package dev.payvouch.core.risk;

import java.time.Duration;

/** A risk signal with source and age. */
public record RiskSignal(String name, String source, double value, Duration age) { }
