package dev.payvouch.core.settlement;

import java.time.Instant;

/**
 * Settlement and finality model (PV-19). Each rail adapter declares what acceptance,
 * authorisation, clearing and settlement mean, whether they can be reversed and how
 * finality is verified. No new settlement guarantee is created.
 */
public final class FinalityModel {
    private FinalityModel() { }

    /** May I release at this risk level? Query. */
    public static boolean mayRelease(FinalityProfile profile, SettlementStage stage,
                                     long amountMinor, long riskLimitMinor) {
        // Cannot release if finality not verified.
        if (!profile.finalityVerified()) return false;
        // Cannot release if stage is not settled.
        if (stage != SettlementStage.SETTLED) return false;
        // Cannot release if amount exceeds risk limit.
        if (amountMinor > riskLimitMinor) return false;
        return true;
    }

    /** Checks if a payment can be reversed. */
    public static boolean canReverse(FinalityProfile profile, SettlementStage stage,
                                     Instant settledAt, Instant now) {
        if (!profile.canReverse()) return false;
        if (stage != SettlementStage.SETTLED) return false;
        return now.isBefore(settledAt.plus(profile.reversalWindow()));
    }
}
