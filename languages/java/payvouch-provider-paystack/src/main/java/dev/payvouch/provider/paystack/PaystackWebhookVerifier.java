package dev.payvouch.provider.paystack;

import dev.payvouch.core.webhooks.WebhookSignatureVerifier;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Verifies Paystack webhook signatures for the inbox pipeline: HMAC-SHA512 of the
 * raw body with the secret key, compared in constant time against x-paystack-signature.
 */
public final class PaystackWebhookVerifier implements WebhookSignatureVerifier {
    private final byte[] keyBytes;

    public PaystackWebhookVerifier(String secretKey) {
        if (secretKey == null || secretKey.isEmpty())
            throw new IllegalArgumentException("Secret key required.");
        this.keyBytes = secretKey.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public boolean verify(byte[] rawBody, Map<String, String> headers) {
        String signature = headers.get("x-paystack-signature");
        if (signature == null || signature.isEmpty()) return false;

        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(keyBytes, "HmacSHA512"));
            String computed = HexFormat.of().formatHex(mac.doFinal(rawBody));
            byte[] computedBytes = computed.getBytes(StandardCharsets.US_ASCII);
            byte[] providedBytes = signature.toLowerCase().getBytes(StandardCharsets.US_ASCII);
            return computedBytes.length == providedBytes.length
                    && java.security.MessageDigest.isEqual(computedBytes, providedBytes);
        } catch (Exception e) {
            return false;
        }
    }
}
