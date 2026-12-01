package dev.payvouch.core.security;

import java.time.Instant;

/** A device-bound session. */
public record DeviceSession(
        String sessionId,
        String deviceId,
        String userRef,
        Instant createdAt,
        Instant expiresAt,
        boolean isRecoverySession) {

    public DeviceSession(String sessionId, String deviceId, String userRef,
                         Instant createdAt, Instant expiresAt) {
        this(sessionId, deviceId, userRef, createdAt, expiresAt, false);
    }
}
