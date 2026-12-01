package dev.payvouch.core.security;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Recovery policy: cooling period and lower limits after sensitive change.
 * Notify trusted channel. No SMS-only recovery for high risk.
 */
public final class RecoveryPolicy {
    /** Cooling period after recovery: 24 hours. */
    public static final Duration COOLING_PERIOD = Duration.ofHours(24);

    /** Post-recovery limit: max amount allowed during cooling period. */
    public static final long POST_RECOVERY_LIMIT_MINOR = 10000; // 100.00

    private RecoveryPolicy() { }

    /** Checks if a payment is allowed during cooling period. */
    public static boolean isAllowedDuringCooling(long amountMinor, Instant recoveryAt, Instant now) {
        if (now.isBefore(recoveryAt.plus(COOLING_PERIOD)))
            return amountMinor <= POST_RECOVERY_LIMIT_MINOR;
        return true; // cooling over
    }

    /** Validates recovery method: no SMS-only for high risk. */
    public static boolean isRecoveryMethodAllowed(String method, boolean isHighRisk) {
        if (isHighRisk && "sms".equals(method)) return false;
        return true;
    }

    /** Creates a recovery event and notifies trusted channel. */
    public static RecoveryEvent createRecoveryEvent(String userRef, String reason, String trustedChannel) {
        return new RecoveryEvent(
                "rec_" + UUID.randomUUID().toString().replace("-", ""),
                userRef, reason, Instant.now(), trustedChannel);
    }
}
