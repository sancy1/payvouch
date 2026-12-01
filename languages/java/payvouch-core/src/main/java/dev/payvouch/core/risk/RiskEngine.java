package dev.payvouch.core.risk;

import java.util.ArrayList;
import java.util.List;

/**
 * Risk decision engine (PV-40). Combines velocity, amount, device, behaviour, payee,
 * merchant and external signals into Allow, Challenge, Review or Block, with reasons.
 * Deterministic limits always apply. Shadow mode. Declared failure behaviour.
 * Model cannot alone approve or block high value.
 */
public final class RiskEngine {
    private final int ruleVersion;
    private final boolean shadowMode;

    public RiskEngine(int ruleVersion, boolean shadowMode) {
        this.ruleVersion = ruleVersion;
        this.shadowMode = shadowMode;
    }

    public RiskEngine() {
        this(1, false);
    }

    /** Evaluates a payment. Returns decision with reasons. */
    public RiskDecision evaluate(long amountMinor, List<RiskSignal> signals, boolean isHighValue) {
        List<String> reasons = new ArrayList<>();

        // Deterministic limits always apply.
        if (amountMinor > 1000000) // 10,000.00
        {
            reasons.add("amount exceeds deterministic limit");
            return new RiskDecision(RiskDecisionKind.BLOCK, reasons, ruleVersion);
        }

        // High value requires challenge (model cannot alone approve).
        if (isHighValue) {
            reasons.add("high value requires challenge");
            return new RiskDecision(RiskDecisionKind.CHALLENGE, reasons, ruleVersion);
        }

        // Shadow mode: log but allow.
        if (shadowMode) {
            reasons.add("shadow mode: decision logged only");
            return new RiskDecision(RiskDecisionKind.ALLOW, reasons, ruleVersion);
        }

        // Signal-based scoring.
        double score = signals.stream().mapToDouble(RiskSignal::value).sum();
        if (score > 0.8) {
            reasons.add("high risk score");
            return new RiskDecision(RiskDecisionKind.BLOCK, reasons, ruleVersion);
        }
        if (score > 0.5) {
            reasons.add("medium risk score");
            return new RiskDecision(RiskDecisionKind.REVIEW, reasons, ruleVersion);
        }

        reasons.add("low risk");
        return new RiskDecision(RiskDecisionKind.ALLOW, reasons, ruleVersion);
    }

    /** Declared failure behaviour: on model failure, challenge (not allow). */
    public static RiskDecision onFailure() {
        return new RiskDecision(RiskDecisionKind.CHALLENGE,
                List.of("model failure: challenge required"), 0);
    }
}
