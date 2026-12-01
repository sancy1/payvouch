package dev.payvouch.core.permits;

import dev.payvouch.core.providers.ProfileFact;
import dev.payvouch.core.providers.ProfileFactStatus;
import dev.payvouch.core.providers.ProfileRegistry;
import dev.payvouch.core.providers.ProviderProfile;
import java.time.Instant;

/**
 * Decides whether a permit may be issued for a provider profile and evidence kind.
 * An unverified profile yields no permit, ever. Conclusive absence requires the
 * profile's not_found_conclusive fact to be documented or better. Resend-safe requires
 * the profile to document that a resend with the same reference cannot execute twice.
 */
public final class PermitPolicy {
    private PermitPolicy() { }

    public static boolean canIssue(ProviderProfile profile, PermitEvidenceKind kind, Instant now) {
        if (profile == null) return false;
        // IN-01 reads the live profile status: expired or drifted profiles yield no permit.
        if (!ProfileRegistry.isLive(profile, now)) return false;
        return switch (kind) {
            case CONFIRMED_REJECTION, PROVEN_NEVER_DISPATCHED, CONFIRMED_CANCELLATION -> true;
            case CONCLUSIVE_ABSENCE -> factAtLeast(profile, "not_found_conclusive", ProfileFactStatus.DOCUMENTED);
            case RESEND_SAFE -> factAtLeast(profile, "concurrent_same_reference", ProfileFactStatus.DOCUMENTED)
                    || factAtLeast(profile, "initiate_idempotency", ProfileFactStatus.DOCUMENTED);
        };
    }

    private static boolean factAtLeast(ProviderProfile profile, String fact, ProfileFactStatus minimum) {
        ProfileFact f = profile.facts().get(fact);
        return f != null && f.status().ordinal() >= minimum.ordinal();
    }
}
