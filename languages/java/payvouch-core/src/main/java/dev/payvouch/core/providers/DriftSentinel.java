package dev.payvouch.core.providers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Drift sentinel (IN-02). Scheduled sandbox probes check the profile.
 * A probe can only tighten automatically, never loosen.
 */
public final class DriftSentinel {
    private DriftSentinel() { }

    /**
     * Compares observed probe facts against the profile. Returns a tightened profile:
     * mismatched facts are downgraded to Unverified, and safe_for_retry/safe_for_failover
     * are cleared if critical facts drift. Never upgrades a fact.
     */
    public static ProviderProfile applyProbe(ProviderProfile profile, Map<String, String> observedFacts) {
        Map<String, ProfileFact> tightenedFacts = new HashMap<>(profile.facts());
        boolean drifted = false;

        for (Map.Entry<String, String> e : observedFacts.entrySet()) {
            ProfileFact fact = tightenedFacts.get(e.getKey());
            if (fact == null) continue;
            if (!fact.value().equals(e.getValue())) {
                // Drift: downgrade to Unverified. Never loosen.
                List<String> evidence = new ArrayList<>(fact.evidence());
                evidence.add("drift-detected");
                tightenedFacts.put(e.getKey(), new ProfileFact(fact.value(), ProfileFactStatus.UNVERIFIED, evidence));
                drifted = true;
            }
        }

        boolean safeForRetry = profile.safeForRetry() && !drifted;
        boolean safeForFailover = profile.safeForFailover() && !drifted;

        return new ProviderProfile(profile.provider(), profile.profileVersion() + 1,
                safeForRetry, safeForFailover, tightenedFacts,
                profile.reviewedAt(), profile.expiresAt(), drifted || profile.drifted());
    }
}
