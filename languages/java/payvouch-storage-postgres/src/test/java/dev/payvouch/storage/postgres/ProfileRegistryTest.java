package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.permits.PermitEvidenceKind;
import dev.payvouch.core.permits.PermitPolicy;
import dev.payvouch.core.providers.DriftSentinel;
import dev.payvouch.core.providers.ProfileFact;
import dev.payvouch.core.providers.ProfileFactStatus;
import dev.payvouch.core.providers.ProfileLiveStatus;
import dev.payvouch.core.providers.ProfileRegistry;
import dev.payvouch.core.providers.ProviderProfile;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** T-P3.3-S1-U/I/S: provider behaviour contract and drift sentinel. */
class ProfileRegistryTest {

    private static ProviderProfile makeProfile(boolean safeForRetry, boolean safeForFailover,
                                               Instant expiresAt, boolean drifted) {
        Map<String, ProfileFact> facts = Map.of(
                "not_found_conclusive", new ProfileFact("yes", ProfileFactStatus.DOCUMENTED, List.of("doc")),
                "concurrent_same_reference", new ProfileFact("safe", ProfileFactStatus.DOCUMENTED, List.of("doc")));
        return new ProviderProfile("fake", 1, safeForRetry, safeForFailover, facts,
                Instant.now().minus(1, ChronoUnit.DAYS), expiresAt, drifted);
    }

    private static ProviderProfile makeProfile() {
        return makeProfile(true, true, null, false);
    }

    @Test
    void expiryRules() {
        Instant now = Instant.now();
        ProviderProfile live = makeProfile();
        assertEquals(ProfileLiveStatus.LIVE, ProfileRegistry.getLiveStatus(live, now));
        assertTrue(ProfileRegistry.isLive(live, now));

        ProviderProfile expired = makeProfile(true, true, now.minus(1, ChronoUnit.DAYS), false);
        assertEquals(ProfileLiveStatus.EXPIRED, ProfileRegistry.getLiveStatus(expired, now));
        assertFalse(ProfileRegistry.isLive(expired, now));

        ProviderProfile drifted = makeProfile(true, true, null, true);
        assertEquals(ProfileLiveStatus.DRIFTED, ProfileRegistry.getLiveStatus(drifted, now));
        assertFalse(ProfileRegistry.isLive(drifted, now));

        assertEquals(ProfileLiveStatus.UNVERIFIED, ProfileRegistry.getLiveStatus(null, now));
    }

    @Test
    void expiredProfileBlocksPermits() {
        Instant now = Instant.now();
        ProviderProfile expired = makeProfile(true, true, now.minus(1, ChronoUnit.DAYS), false);
        assertFalse(PermitPolicy.canIssue(expired, PermitEvidenceKind.CONFIRMED_REJECTION, now));

        ProviderProfile live = makeProfile();
        assertTrue(PermitPolicy.canIssue(live, PermitEvidenceKind.CONFIRMED_REJECTION, now));
    }

    @Test
    void driftInjectionTightensPolicyAndBlocksPermits() {
        Instant now = Instant.now();
        ProviderProfile profile = makeProfile();
        // Probe observes a different value for not_found_conclusive.
        Map<String, String> observed = Map.of("not_found_conclusive", "no");
        ProviderProfile tightened = DriftSentinel.applyProbe(profile, observed);

        // Drift detected: fact downgraded, safe flags cleared, version bumped.
        assertEquals(ProfileFactStatus.UNVERIFIED, tightened.facts().get("not_found_conclusive").status());
        assertFalse(tightened.safeForRetry());
        assertFalse(tightened.safeForFailover());
        assertEquals(2, tightened.profileVersion());
        assertTrue(tightened.drifted());

        // Permits blocked: drifted profile is not live.
        assertFalse(PermitPolicy.canIssue(tightened, PermitEvidenceKind.CONCLUSIVE_ABSENCE, now));
        assertFalse(PermitPolicy.canIssue(tightened, PermitEvidenceKind.CONFIRMED_REJECTION, now));
    }

    @Test
    void probeNeverLoosens() {
        ProviderProfile profile = makeProfile(false, false, null, false);
        // Probe observes matching values: no change.
        Map<String, String> observed = Map.of(
                "not_found_conclusive", "yes",
                "concurrent_same_reference", "safe");
        ProviderProfile result = DriftSentinel.applyProbe(profile, observed);
        assertFalse(result.safeForRetry()); // still false: never loosened
        assertFalse(result.safeForFailover());
        assertEquals(ProfileFactStatus.DOCUMENTED, result.facts().get("not_found_conclusive").status());
    }

    @Test
    void runProbesSmoke() {
        Instant now = Instant.now();
        ProviderProfile profile = makeProfile();
        // Simulate a scheduled probe run against the fake provider.
        Map<String, String> observed = Map.of(
                "not_found_conclusive", "yes",
                "concurrent_same_reference", "safe");
        ProviderProfile result = DriftSentinel.applyProbe(profile, observed);
        assertTrue(ProfileRegistry.isLive(result, now));
        assertTrue(PermitPolicy.canIssue(result, PermitEvidenceKind.CONCLUSIVE_ABSENCE, now));
    }
}
