package dev.payvouch.core.providers;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * A reviewed provider profile (conformance/provider-profiles/&lt;provider&gt;/profile.yaml).
 * safe_for_retry / safe_for_failover gate Phase 2 retry and failover behaviour.
 */
public record ProviderProfile(
        String provider,
        int profileVersion,
        boolean safeForRetry,
        boolean safeForFailover,
        Map<String, ProfileFact> facts,
        Instant reviewedAt,
        Instant expiresAt,
        boolean drifted) {

    public ProviderProfile(String provider, int profileVersion, boolean safeForRetry,
                           boolean safeForFailover, Map<String, ProfileFact> facts) {
        this(provider, profileVersion, safeForRetry, safeForFailover, facts, null, null, false);
    }
}
