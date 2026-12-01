package dev.payvouch.core.routing;

import dev.payvouch.core.permits.PermitEvidenceKind;
import dev.payvouch.core.permits.PermitPolicy;
import dev.payvouch.core.providers.ProviderProfile;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Safe routing (PV-21). Chooses a provider by eligibility, cost, success rate and health.
 * Rules are explainable and versioned. Failover requires a permit; timeout alone never fails over.
 */
public final class RoutingPolicy {
    public static final int VERSION = 1;

    private RoutingPolicy() { }

    /** Selects the best eligible provider. Returns null if none eligible. */
    public static RouteDecision selectProvider(List<RoutingCandidate> candidates) {
        List<RoutingCandidate> eligible = candidates.stream()
                .filter(c -> c.eligible() && c.healthy()).toList();
        if (eligible.isEmpty()) return null;

        // Rule 1: highest success rate.
        RoutingCandidate best = eligible.stream()
                .sorted(Comparator.comparingDouble(RoutingCandidate::successRate).reversed()
                        .thenComparingLong(RoutingCandidate::costMinor))
                .findFirst().orElseThrow();
        String reason = String.format(Locale.ROOT,
                "v%d: selected %s (success=%.2f, cost=%d, healthy=%s)",
                VERSION, best.providerId(), best.successRate(), best.costMinor(), best.healthy());
        return new RouteDecision(best.providerId(), reason);
    }

    /**
     * Failover guard: failover requires a permit. Timeout alone never fails over.
     */
    public static boolean canFailover(ProviderProfile profile, PermitEvidenceKind evidenceKind, Instant now) {
        // Timeout is not a permit evidence kind; it never fails over.
        if (evidenceKind == PermitEvidenceKind.RESEND_SAFE && profile == null) return false;
        return PermitPolicy.canIssue(profile, evidenceKind, now);
    }
}
