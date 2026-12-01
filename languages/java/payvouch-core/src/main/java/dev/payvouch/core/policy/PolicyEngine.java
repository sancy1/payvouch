package dev.payvouch.core.policy;

import java.time.Instant;
import java.util.List;

/**
 * Policy-as-code and jurisdiction profiles (PV-43). Expresses limits, authentication,
 * residency, retention and approval rules as versioned, testable policy data.
 * Profiles are examples for counsel, not compliance guarantees.
 */
public final class PolicyEngine {
    private PolicyEngine() { }

    /** Evaluates a rule against a context. Returns true if rule applies. */
    public static boolean evaluate(PolicyRule rule, PolicyContext context) {
        if (!rule.enabled()) return false;
        if (rule.effectiveFrom().isAfter(context.now())) return false; // not yet effective
        return true;
    }

    /** Gets active rules for a jurisdiction at a given time. */
    public static List<PolicyRule> getActiveRules(JurisdictionProfile profile, Instant now) {
        PolicyContext ctx = new PolicyContext(now);
        return profile.rules().stream().filter(r -> evaluate(r, ctx)).toList();
    }

    /** Checks if a policy change can be rolled back (version switch). */
    public static boolean canRollback(JurisdictionProfile current, JurisdictionProfile previous, Instant now) {
        return previous.profileVersion() < current.profileVersion()
                && !previous.effectiveFrom().isAfter(now);
    }
}
