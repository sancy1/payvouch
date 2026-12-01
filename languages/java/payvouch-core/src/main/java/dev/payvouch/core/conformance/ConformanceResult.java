package dev.payvouch.core.conformance;

/** A conformance check result. */
public record ConformanceResult(boolean passed, String difference, CheckStage stage, String caseId) { }
