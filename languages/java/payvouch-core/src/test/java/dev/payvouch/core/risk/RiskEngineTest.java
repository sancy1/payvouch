package dev.payvouch.core.risk;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T-P4.2-S2-U/I/S: risk decision engine (ported from dotnet RiskEngineTests). */
class RiskEngineTest {

    @Test
    void decisionTables() {
        RiskEngine engine = new RiskEngine(1, false);

        RiskDecision low = engine.evaluate(10000, List.of(), false);
        assertEquals(RiskDecisionKind.ALLOW, low.kind());

        RiskDecision high = engine.evaluate(10000, List.of(), true);
        assertEquals(RiskDecisionKind.CHALLENGE, high.kind());

        RiskDecision over = engine.evaluate(2000000, List.of(), false);
        assertEquals(RiskDecisionKind.BLOCK, over.kind());

        List<RiskSignal> signals = List.of(new RiskSignal("velocity", "internal", 0.9, Duration.ZERO));
        RiskDecision scored = engine.evaluate(10000, signals, false);
        assertEquals(RiskDecisionKind.BLOCK, scored.kind());
    }

    @Test
    void modelOutage() {
        RiskDecision failure = RiskEngine.onFailure();
        assertEquals(RiskDecisionKind.CHALLENGE, failure.kind());
    }

    @Test
    void shadowMode() {
        RiskEngine engine = new RiskEngine(1, true);
        RiskDecision decision = engine.evaluate(10000, List.of(), false);
        assertEquals(RiskDecisionKind.ALLOW, decision.kind());
        assertTrue(decision.reasons().get(0).contains("shadow mode"));
    }

    @Test
    void scoreAPaymentSmoke() {
        RiskEngine engine = new RiskEngine(1, false);
        List<RiskSignal> signals = List.of(
                new RiskSignal("velocity", "internal", 0.4, Duration.ZERO),
                new RiskSignal("device", "internal", 0.2, Duration.ZERO));
        RiskDecision decision = engine.evaluate(50000, signals, false);
        assertEquals(RiskDecisionKind.REVIEW, decision.kind());
        assertEquals(1, decision.ruleVersion());
    }
}
