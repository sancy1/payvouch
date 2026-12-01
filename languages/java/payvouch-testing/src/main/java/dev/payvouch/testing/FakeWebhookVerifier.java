package dev.payvouch.testing;

import dev.payvouch.core.webhooks.WebhookSignatureVerifier;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Test webhook verifier: HMAC-SHA256 of the raw body with a test secret, constant-time compare. */
public final class FakeWebhookVerifier implements WebhookSignatureVerifier {
    private final byte[] secret;
    public static final String SIGNATURE_HEADER = "x-fake-signature";

    public FakeWebhookVerifier(String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
    }

    public String sign(byte[] rawBody) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(rawBody));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public boolean verify(byte[] rawBody, Map<String, String> headers) {
        String provided = headers.get(SIGNATURE_HEADER);
        if (provided == null) return false;
        String expected = sign(rawBody);
        byte[] providedBytes = provided.getBytes(StandardCharsets.UTF_8);
        byte[] expectedBytes = expected.getBytes(StandardCharsets.UTF_8);
        return providedBytes.length == expectedBytes.length
                && java.security.MessageDigest.isEqual(providedBytes, expectedBytes);
    }
}
