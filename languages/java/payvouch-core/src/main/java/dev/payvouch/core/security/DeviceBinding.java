package dev.payvouch.core.security;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Device binding and safe recovery (PV-32). Ties payment sessions to known devices
 * and restricts payment power after password reset, recovery or device change.
 * No SMS-only recovery for high risk.
 */
public final class DeviceBinding {
    private DeviceBinding() { }

    /** Creates a device-bound session. */
    public static DeviceSession createSession(String userRef, String deviceId, Duration ttl, boolean isRecovery) {
        Instant now = Instant.now();
        return new DeviceSession(
                "sess_" + UUID.randomUUID().toString().replace("-", ""),
                deviceId, userRef, now, now.plus(ttl), isRecovery);
    }

    public static DeviceSession createSession(String userRef, String deviceId, Duration ttl) {
        return createSession(userRef, deviceId, ttl, false);
    }

    /** Checks if a session is valid for a device. */
    public static boolean isValidForDevice(DeviceSession session, String deviceId, Instant now) {
        if (session.expiresAt() != null && session.expiresAt().isBefore(now)) return false;
        return session.deviceId().equals(deviceId);
    }
}
