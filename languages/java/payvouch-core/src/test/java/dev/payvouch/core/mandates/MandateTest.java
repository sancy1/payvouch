package dev.payvouch.core.mandates;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** T-P5.3-S1-U/I/S: delegated, agent and device mandates (ported from dotnet MandateTests). */
class MandateTest {

    private static Mandate mandate() {
        return new Mandate("mandate-1", "principal-1", "agent-1",
                10000, 50000, "payee-1", "goods",
                Instant.now().plus(Duration.ofDays(30)), "device-1", 5000);
    }

    @Test
    void limitProperties() {
        Mandate mandate = mandate();
        Instant now = Instant.now();

        MandateRequest request = new MandateRequest("mandate-1", 5000, "payee-1", "goods", "device-1", now);
        assertTrue(MandateService.isWithinLimits(mandate, request, 0));

        MandateRequest over = new MandateRequest("mandate-1", 15000, "payee-1", "goods", "device-1", now);
        assertFalse(MandateService.isWithinLimits(mandate, over, 0));

        MandateRequest period = new MandateRequest("mandate-1", 5000, "payee-1", "goods", "device-1", now);
        assertFalse(MandateService.isWithinLimits(mandate, period, 48000));

        MandateRequest wrongPayee = new MandateRequest("mandate-1", 5000, "payee-2", "goods", "device-1", now);
        assertFalse(MandateService.isWithinLimits(mandate, wrongPayee, 0));

        MandateRequest wrongDevice = new MandateRequest("mandate-1", 5000, "payee-1", "goods", "device-2", now);
        assertFalse(MandateService.isWithinLimits(mandate, wrongDevice, 0));
    }

    @Test
    void concurrentAgents() {
        Mandate mandate = mandate();
        Instant now = Instant.now();
        MandateRequest req1 = new MandateRequest("mandate-1", 10000, "payee-1", "goods", "device-1", now);
        MandateRequest req2 = new MandateRequest("mandate-1", 10000, "payee-1", "goods", "device-1", now);
        assertTrue(MandateService.isWithinLimits(mandate, req1, 0));
        assertFalse(MandateService.isWithinLimits(mandate, req2, 45000)); // period exceeded
    }

    @Test
    void oneMandatedPaymentSmoke() {
        Mandate mandate = mandate();
        Instant now = Instant.now();
        MandateRequest request = new MandateRequest("mandate-1", 6000, "payee-1", "goods", "device-1", now);
        assertTrue(MandateService.isWithinLimits(mandate, request, 0));
        assertTrue(MandateService.requiresApproval(mandate, request)); // above threshold
    }

    @Test
    void revocationImmediate() {
        Mandate mandate = mandate();
        Mandate revoked = MandateService.revoke(mandate);
        Instant now = Instant.now();
        MandateRequest request = new MandateRequest("mandate-1", 5000, "payee-1", "goods", "device-1", now);
        assertFalse(MandateService.isWithinLimits(revoked, request, 0));
    }
}
