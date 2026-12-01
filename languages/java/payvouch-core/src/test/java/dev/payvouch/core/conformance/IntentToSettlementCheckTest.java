package dev.payvouch.core.conformance;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** T-P4.4-S2-U/I/S: intent-to-settlement check (ported from dotnet IntentToSettlementCheckTests). */
class IntentToSettlementCheckTest {

    @Test
    void differenceRules() {
        ConformanceResult pass = IntentToSettlementCheck.check(
                CheckStage.ACCEPTANCE, "10000", "NGN", "10000", "NGN", List.of());
        assertTrue(pass.passed());

        ConformanceResult fail = IntentToSettlementCheck.check(
                CheckStage.ACCEPTANCE, "10000", "NGN", "9999", "NGN", List.of());
        assertFalse(fail.passed());
        assertNotNull(fail.caseId());

        List<ExpectedDifference> declared = List.of(
                new ExpectedDifference("amount", "9999", "provider fee"));
        ConformanceResult pass2 = IntentToSettlementCheck.check(
                CheckStage.ACCEPTANCE, "10000", "NGN", "9999", "NGN", declared);
        assertTrue(pass2.passed());
    }

    @Test
    void threeStageInjection() {
        ConformanceResult acceptance = IntentToSettlementCheck.check(
                CheckStage.ACCEPTANCE, "10000", "NGN", "9999", "NGN", List.of());
        assertFalse(acceptance.passed());

        ConformanceResult webhook = IntentToSettlementCheck.check(
                CheckStage.WEBHOOK, "10000", "NGN", "9999", "NGN", List.of());
        assertFalse(webhook.passed());

        ConformanceResult recon = IntentToSettlementCheck.check(
                CheckStage.RECONCILIATION, "10000", "NGN", "9999", "NGN", List.of());
        assertFalse(recon.passed());
    }

    @Test
    void showOneCaughtDriftSmoke() {
        ConformanceResult result = IntentToSettlementCheck.check(
                CheckStage.RECONCILIATION, "10000", "NGN", "10001", "NGN", List.of());
        assertFalse(result.passed());
        assertTrue(result.difference().contains("amount mismatch"));
    }
}
