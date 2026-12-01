package dev.payvouch.core.devices;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Mobile and terminal integration (PV-26). Secure server-side contracts for mobile
 * apps and certified point-of-sale terminals: device identity, session binding and
 * amount confirmation. No card-reading kernel.
 */
public final class DeviceIntegration {
    private DeviceIntegration() { }

    /** Creates a server-side intent. Client cannot modify amount, payee or outcome. */
    public static DeviceIntent createIntent(String deviceId, long amountMinor, String currency,
                                             String payeeRef, String sessionId, Instant now) {
        return new DeviceIntent(
                "intent_" + UUID.randomUUID().toString().replace("-", ""),
                deviceId,
                amountMinor,
                currency,
                payeeRef,
                sessionId,
                now,
                false);
    }

    /** Verifies platform attestation. */
    public static AttestationResult verifyAttestation(String deviceId, String platform, String attestationToken) {
        if (attestationToken == null || attestationToken.isEmpty())
            return new AttestationResult(false, platform, "missing token");
        // Simplified: token must match device ID hash.
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest((deviceId + platform).getBytes(StandardCharsets.UTF_8));
            String expected = HexFormat.of().formatHex(hash);
            if (!attestationToken.equals(expected))
                return new AttestationResult(false, platform, "invalid token");
            return new AttestationResult(true, platform, null);
        } catch (Exception e) {
            return new AttestationResult(false, platform, "invalid token");
        }
    }

    /** Confirms amount on device. Modified client cannot change amount. */
    public static boolean confirmAmount(DeviceIntent intent, long confirmedAmountMinor) {
        return intent.amountMinor() == confirmedAmountMinor;
    }
}
