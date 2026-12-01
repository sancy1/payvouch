package dev.payvouch.core.providers;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * Profile registry (IN-02). Computes the live status of a provider profile.
 * IN-01 (Execution Permit) reads the live profile status.
 */
public final class ProfileRegistry {
    private ProfileRegistry() { }

    /** Returns the live status of a profile at the given time. */
    public static ProfileLiveStatus getLiveStatus(ProviderProfile profile, Instant now) {
        if (profile == null) return ProfileLiveStatus.UNVERIFIED;
        if (profile.expiresAt() != null && profile.expiresAt().isBefore(now)) return ProfileLiveStatus.EXPIRED;
        if (profile.drifted()) return ProfileLiveStatus.DRIFTED;
        return ProfileLiveStatus.LIVE;
    }

    /** True only if the profile is live (not expired, drifted or unverified). */
    public static boolean isLive(ProviderProfile profile, Instant now) {
        return getLiveStatus(profile, now) == ProfileLiveStatus.LIVE;
    }
}

