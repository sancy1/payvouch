package dev.payvouch.core.conformance;

import java.util.List;
import java.util.UUID;

/**
 * Intent-to-settlement check (IN-04). Compares what was approved with what the provider
 * accepted, what the webhook reported and what finally settled. Never auto-accepts
 * an undeclared difference.
 */
public final class IntentToSettlementCheck {
    private IntentToSettlementCheck() { }

    /** Runs the check at a stage. Returns result; undeclared differences hold and open case. */
    public static ConformanceResult check(
            CheckStage stage,
            String approvedAmount,
            String approvedCurrency,
            String observedAmount,
            String observedCurrency,
            List<ExpectedDifference> expectedDifferences) {

        // Check amount.
        if (!approvedAmount.equals(observedAmount)) {
            boolean declared = expectedDifferences.stream()
                    .anyMatch(d -> d.field().equals("amount") && d.expectedValue().equals(observedAmount));
            if (!declared)
                return new ConformanceResult(false,
                        "amount mismatch: approved=" + approvedAmount + ", observed=" + observedAmount,
                        stage, "case_" + UUID.randomUUID().toString().replace("-", ""));
        }

        // Check currency.
        if (!approvedCurrency.equals(observedCurrency)) {
            boolean declared = expectedDifferences.stream()
                    .anyMatch(d -> d.field().equals("currency") && d.expectedValue().equals(observedCurrency));
            if (!declared)
                return new ConformanceResult(false,
                        "currency mismatch: approved=" + approvedCurrency + ", observed=" + observedCurrency,
                        stage, "case_" + UUID.randomUUID().toString().replace("-", ""));
        }

        return new ConformanceResult(true, null, stage, null);
    }
}
