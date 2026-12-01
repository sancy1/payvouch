package dev.payvouch.core.devices;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

/** T-P6.1-S1-U/I/S: mobile and terminal integration (ported from dotnet DeviceIntegrationTests). */
class DeviceIntegrationTest {

    @Test
    void contractTests() {
        DeviceIntent intent = DeviceIntegration.createIntent(
                "device-1", 10000, "NGN", "payee-1", "session-1", Instant.now());
        assertEquals(10000, intent.amountMinor());
        assertEquals("payee-1", intent.payeeRef());
        assertFalse(intent.attested());
    }

    @Test
    void tamperedClient() {
        DeviceIntent intent = DeviceIntegration.createIntent(
                "device-1", 10000, "NGN", "payee-1", "session-1", Instant.now());

        assertFalse(DeviceIntegration.confirmAmount(intent, 9999));
        assertEquals("payee-1", intent.payeeRef());
    }

    @Test
    void oneDeviceFlowSmoke() throws Exception {
        DeviceIntent intent = DeviceIntegration.createIntent(
                "device-1", 10000, "NGN", "payee-1", "session-1", Instant.now());
        assertTrue(DeviceIntegration.confirmAmount(intent, 10000));

        String token = HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256")
                        .digest(("device-1" + "android").getBytes(StandardCharsets.UTF_8)))
                .toLowerCase();
        AttestationResult attestation = DeviceIntegration.verifyAttestation("device-1", "android", token);
        assertTrue(attestation.attested());
    }
}
