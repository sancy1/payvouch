package dev.payvouch.core.risk;

import java.util.List;

/** A risk decision with reasons. */
public record RiskDecision(RiskDecisionKind kind, List<String> reasons, int ruleVersion) { }
