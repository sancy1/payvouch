package dev.payvouch.core.conformance;

/** Declared expected difference. */
public record ExpectedDifference(String field, String expectedValue, String reason) { }
