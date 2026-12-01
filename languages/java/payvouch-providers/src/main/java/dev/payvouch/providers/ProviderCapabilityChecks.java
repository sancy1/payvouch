package dev.payvouch.providers;

import dev.payvouch.core.providers.ProfileFactStatus;
import dev.payvouch.core.providers.ProviderProfile;

/** Declared provider capabilities, read from the reviewed profile facts. */
public final class ProviderCapabilityChecks {
    private ProviderCapabilityChecks() { }

    public static boolean supportsRefund(ProviderProfile profile) {
        return factAtLeast(profile, "refund", ProfileFactStatus.DOCUMENTED);
    }

    public static boolean supportsVoid(ProviderProfile profile) {
        return factAtLeast(profile, "void", ProfileFactStatus.DOCUMENTED);
    }

    public static boolean supportsDispute(ProviderProfile profile) {
        return factAtLeast(profile, "dispute", ProfileFactStatus.DOCUMENTED);
    }

    public static void requireRefund(ProviderProfile profile) {
        if (!supportsRefund(profile))
            throw new CapabilityGapException("refund", profile == null ? "unknown" : profile.provider());
    }

    public static void requireVoid(ProviderProfile profile) {
        if (!supportsVoid(profile))
            throw new CapabilityGapException("void", profile == null ? "unknown" : profile.provider());
    }

    public static void requireDispute(ProviderProfile profile) {
        if (!supportsDispute(profile))
            throw new CapabilityGapException("dispute", profile == null ? "unknown" : profile.provider());
    }

    private static boolean factAtLeast(ProviderProfile profile, String fact, ProfileFactStatus minimum) {
        if (profile == null) return false;
        var f = profile.facts().get(fact);
        return f != null && f.status().compareTo(minimum) >= 0;
    }
}
