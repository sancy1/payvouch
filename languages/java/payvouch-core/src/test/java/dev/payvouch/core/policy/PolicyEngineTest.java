package dev.payvouch.core.policy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T-P4.2-S1-U/I/S: policy-as-code and jurisdiction profiles (ported from dotnet PolicyEngineTests). */
class PolicyEngineTest {

    private static JurisdictionProfile nigeriaProfile(int version) {
        Instant effective = Instant.now().minus(Duration.ofDays(30));
        return new JurisdictionProfile("NG", version, effective, List.of(
                new PolicyRule("ng-limit-1", "Max transaction limit", version, effective,
                        "counsel", "CBN guidelines", true),
                new PolicyRule("ng-auth-1", "Require 2FA for high value", version, effective,
                        "counsel", "CBN guidelines", true)));
    }

    @Test
    void ruleTests() {
        PolicyRule rule = new PolicyRule("r1", "test", 1,
                Instant.now().minus(Duration.ofDays(1)), "reviewer", "source", true);
        assertTrue(PolicyEngine.evaluate(rule, new PolicyContext(Instant.now())));

        PolicyRule future = new PolicyRule("r2", "future", 1,
                Instant.now().plus(Duration.ofDays(1)), "reviewer", "source", true);
        assertFalse(PolicyEngine.evaluate(future, new PolicyContext(Instant.now())));

        PolicyRule disabled = new PolicyRule("r3", "disabled", 1,
                Instant.now().minus(Duration.ofDays(1)), "reviewer", "source", false);
        assertFalse(PolicyEngine.evaluate(disabled, new PolicyContext(Instant.now())));
    }

    @Test
    void versionSwitch() {
        JurisdictionProfile v1 = nigeriaProfile(1);
        JurisdictionProfile v2 = nigeriaProfile(2);
        Instant now = Instant.now();
        assertTrue(PolicyEngine.canRollback(v2, v1, now));
        assertFalse(PolicyEngine.canRollback(v1, v2, now)); // cannot rollback to newer
    }

    @Test
    void loadAProfileSmoke() {
        JurisdictionProfile profile = nigeriaProfile(1);
        List<PolicyRule> active = PolicyEngine.getActiveRules(profile, Instant.now());
        assertEquals(2, active.size());
        assertTrue(active.stream().allMatch(PolicyRule::enabled));
    }
}
