package dev.payvouch.core.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** T-P3.5-S4-U/I/S: device binding and safe recovery (ported from dotnet DeviceBindingTests). */
class DeviceBindingTest {

    @Test
    void deviceBoundSessions() {
        DeviceSession session = DeviceBinding.createSession("user-1", "device-1", Duration.ofHours(1));
        assertEquals("device-1", session.deviceId());
        assertTrue(DeviceBinding.isValidForDevice(session, "device-1", Instant.now()));
        assertFalse(DeviceBinding.isValidForDevice(session, "device-2", Instant.now()));
    }

    @Test
    void coolingPeriodAndLowerLimits() {
        Instant recoveryAt = Instant.now();
        Instant duringCooling = recoveryAt.plus(Duration.ofHours(1));
        Instant afterCooling = recoveryAt.plus(Duration.ofHours(25));

        assertTrue(RecoveryPolicy.isAllowedDuringCooling(5000, recoveryAt, duringCooling));
        assertFalse(RecoveryPolicy.isAllowedDuringCooling(20000, recoveryAt, duringCooling));

        assertTrue(RecoveryPolicy.isAllowedDuringCooling(20000, recoveryAt, afterCooling));
    }

    @Test
    void noSmsOnlyRecoveryForHighRisk() {
        assertFalse(RecoveryPolicy.isRecoveryMethodAllowed("sms", true));
        assertTrue(RecoveryPolicy.isRecoveryMethodAllowed("email", true));
        assertTrue(RecoveryPolicy.isRecoveryMethodAllowed("sms", false));
    }

    @Test
    void notifyTrustedChannel() {
        RecoveryEvent evt = RecoveryPolicy.createRecoveryEvent("user-1", "password reset", "email:user@example.com");
        assertEquals("email:user@example.com", evt.trustedChannelNotified());
        assertEquals("password reset", evt.reason());
    }

    @Test
    void takeoverSimulation() {
        Instant recoveryAt = Instant.now();
        Instant now = recoveryAt.plus(Duration.ofHours(1));
        assertFalse(RecoveryPolicy.isAllowedDuringCooling(50000, recoveryAt, now));
        assertTrue(RecoveryPolicy.isAllowedDuringCooling(5000, recoveryAt, now));
    }

    @Test
    void recoverTestAccountSmoke() {
        DeviceSession session = DeviceBinding.createSession("user-1", "device-new", Duration.ofHours(1), true);
        assertTrue(session.isRecoverySession());
        RecoveryEvent evt = RecoveryPolicy.createRecoveryEvent("user-1", "device change", "email:user@example.com");
        assertNotNull(evt);
    }
}
