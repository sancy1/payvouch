package dev.payvouch.core.routing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.permits.PermitEvidenceKind;
import dev.payvouch.core.providers.ProfileFact;
import dev.payvouch.core.providers.ProfileFactStatus;
import dev.payvouch.core.providers.ProviderProfile;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** T-P3.3-S3-U/I/S: safe routing and failover (ported from dotnet RoutingTests). */
class RoutingTest {

    private static ProviderProfile liveProfile() {
        return new ProviderProfile("fake", 1, true, true,
                Map.of("not_found_conclusive", new ProfileFact("yes",
                        ProfileFactStatus.DOCUMENTED, List.of("doc"))),
                Instant.now().minus(Duration.ofDays(1)), null, false);
    }

    @Test
    void eligibilityTests() {
        List<RoutingCandidate> candidates = List.of(
                new RoutingCandidate("a", true, 100, 0.9, true),
                new RoutingCandidate("b", true, 50, 0.95, true),
                new RoutingCandidate("c", false, 10, 1.0, true), // ineligible
                new RoutingCandidate("d", true, 10, 1.0, false)); // unhealthy
        RouteDecision decision = RoutingPolicy.selectProvider(candidates);
        assertNotNull(decision);
        assertEquals("b", decision.providerId()); // highest success rate among eligible+healthy
        assertTrue(decision.reason().contains("v1"));
        assertTrue(decision.reason().contains("b"));
    }

    @Test
    void noEligibleProviderReturnsNull() {
        List<RoutingCandidate> candidates = List.of(
                new RoutingCandidate("a", false, 100, 0.9, true));
        assertNull(RoutingPolicy.selectProvider(candidates));
    }

    @Test
    void failoverRequiresPermit() {
        ProviderProfile profile = liveProfile();
        Instant now = Instant.now();
        assertTrue(RoutingPolicy.canFailover(profile, PermitEvidenceKind.CONFIRMED_REJECTION, now));
        assertTrue(RoutingPolicy.canFailover(profile, PermitEvidenceKind.CONCLUSIVE_ABSENCE, now));
        assertFalse(RoutingPolicy.canFailover(null, PermitEvidenceKind.CONFIRMED_REJECTION, now));
    }

    @Test
    void timeoutAloneNeverFailsOver() {
        ProviderProfile profile = liveProfile();
        Instant now = Instant.now();
        // ResendSafe requires documented concurrent_same_reference or initiate_idempotency.
        // Our profile lacks those facts, so ResendSafe is denied.
        assertFalse(RoutingPolicy.canFailover(profile, PermitEvidenceKind.RESEND_SAFE, now));
    }

    @Test
    void outageDrillNoTwoSuccessfulCharges() {
        ProviderProfile profile = liveProfile();
        Instant now = Instant.now();
        boolean canFailover = RoutingPolicy.canFailover(profile, PermitEvidenceKind.RESEND_SAFE, now);
        assertFalse(canFailover); // timeout/unknown cannot fail over

        assertFalse(LateSuccessDetector.requiresVoidOrRefund(true, false));
    }

    @Test
    void lateSuccessRequiresVoidOrRefund() {
        assertTrue(LateSuccessDetector.requiresVoidOrRefund(true, true));
        assertFalse(LateSuccessDetector.requiresVoidOrRefund(false, true));
    }

    @Test
    void routeATestPaymentSmoke() {
        List<RoutingCandidate> candidates = List.of(
                new RoutingCandidate("fake", true, 100, 0.9, true),
                new RoutingCandidate("fake2", true, 100, 0.9, true));
        RouteDecision decision = RoutingPolicy.selectProvider(candidates);
        assertNotNull(decision);
        assertTrue(decision.providerId().equals("fake") || decision.providerId().equals("fake2"));
    }
}
