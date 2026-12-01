package dev.payvouch.provider.privy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * PV-51: Privy webhook signature verification. Privy uses Svix (Standard Webhooks):
 * signature = base64(HMAC-SHA256(key=base64decode(secret after "whsec_"),
 *   msg="{svix-id}.{svix-timestamp}.{rawBody}")), compared constant-time against the
 * space-delimited "v1,&lt;sig&gt;" entries in svix-signature. Timestamp tolerance prevents replay.
 * Docs: https://docs.svix.com/receiving/verifying-payloads/how-manual (read 2026-11-29)
 */
public final class PrivyWebhookVerifier {
    public static final int DEFAULT_TOLERANCE_SECONDS = 300;

    private PrivyWebhookVerifier() { }

    /** Verifies a Privy webhook. Returns true only if signature AND timestamp are valid. */
    public static boolean verify(byte[] rawBody, String svixId, String svixTimestamp,
                                 String svixSignature, String signingSecret) {
        return verify(rawBody, svixId, svixTimestamp, svixSignature, signingSecret,
                DEFAULT_TOLERANCE_SECONDS, null);
    }

    /** Verifies a Privy webhook with explicit tolerance and clock. */
    public static boolean verify(byte[] rawBody, String svixId, String svixTimestamp,
                                 String svixSignature, String signingSecret,
                                 int toleranceSeconds, Long nowUnixSeconds) {
        if (svixId == null || svixId.isEmpty() || svixTimestamp == null || svixTimestamp.isEmpty()
                || svixSignature == null || svixSignature.isEmpty()
                || signingSecret == null || signingSecret.isEmpty())
            return false;

        // Timestamp tolerance (replay protection)
        long ts;
        try {
            ts = Long.parseLong(svixTimestamp);
        } catch (NumberFormatException e) {
            return false;
        }
        long now = nowUnixSeconds != null ? nowUnixSeconds
                : java.time.Instant.now().getEpochSecond();
        if (Math.abs(now - ts) > toleranceSeconds) return false;

        // Secret: "whsec_<base64>" — use the base64 portion as HMAC key
        String secretPart = signingSecret.startsWith("whsec_")
                ? signingSecret.substring("whsec_".length()) : signingSecret;
        byte[] key;
        try {
            key = Base64.getDecoder().decode(secretPart);
        } catch (IllegalArgumentException e) {
            return false;
        }

        byte[] prefix = (svixId + "." + svixTimestamp + ".").getBytes(StandardCharsets.UTF_8);
        byte[] signedContent = new byte[prefix.length + rawBody.length];
        System.arraycopy(prefix, 0, signedContent, 0, prefix.length);
        System.arraycopy(rawBody, 0, signedContent, prefix.length, rawBody.length);

        String expected;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            expected = Base64.getEncoder().encodeToString(mac.doFinal(signedContent));
        } catch (Exception e) {
            return false;
        }

        // svix-signature: space-delimited "v1,<sig>" entries; accept any match
        for (String entry : svixSignature.split(" ")) {
            if (entry.isEmpty()) continue;
            int comma = entry.indexOf(',');
            if (comma < 0) continue;
            String version = entry.substring(0, comma);
            String sig = entry.substring(comma + 1);
            if (!version.equals("v1")) continue;
            byte[] expectedBytes = expected.getBytes(StandardCharsets.US_ASCII);
            byte[] sigBytes = sig.getBytes(StandardCharsets.US_ASCII);
            if (expectedBytes.length == sigBytes.length
                    && java.security.MessageDigest.isEqual(expectedBytes, sigBytes))
                return true;
        }
        return false;
    }
}
