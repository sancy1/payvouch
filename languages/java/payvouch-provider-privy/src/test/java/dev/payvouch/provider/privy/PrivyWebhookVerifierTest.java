package dev.payvouch.provider.privy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.custody.SigningRequest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

/** PV-51: Privy webhook (Svix) signature verification tests. */
class PrivyWebhookVerifierTest {
    private static final String SECRET = "whsec_" + Base64.getEncoder().encodeToString(
            "test-secret-key-32bytes-padding!!".getBytes(StandardCharsets.UTF_8));

    private record Signed(byte[] body, String id, String ts, String sig) { }

    private static Signed sign(byte[] body, String secret, Long ts) throws Exception {
        String s = secret != null ? secret : SECRET;
        String id = "msg_test123";
        String timestamp = String.valueOf(ts != null ? ts : Instant.now().getEpochSecond());
        byte[] key = Base64.getDecoder().decode(s.substring("whsec_".length()));
        byte[] prefix = (id + "." + timestamp + ".").getBytes(StandardCharsets.UTF_8);
        byte[] signedContent = new byte[prefix.length + body.length];
        System.arraycopy(prefix, 0, signedContent, 0, prefix.length);
        System.arraycopy(body, 0, signedContent, prefix.length, body.length);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        String sig = Base64.getEncoder().encodeToString(mac.doFinal(signedContent));
        return new Signed(body, id, timestamp, "v1," + sig);
    }

    @Test
    void validSignatureVerifies() throws Exception {
        byte[] body = "{\"type\":\"transaction.confirmed\"}".getBytes(StandardCharsets.UTF_8);
        Signed s = sign(body, null, null);
        assertTrue(PrivyWebhookVerifier.verify(s.body(), s.id(), s.ts(), s.sig(), SECRET));
    }

    @Test
    void tamperedBodyFails() throws Exception {
        byte[] body = "{\"type\":\"transaction.confirmed\"}".getBytes(StandardCharsets.UTF_8);
        Signed s = sign(body, null, null);
        byte[] tampered = "{\"type\":\"transaction.failed\"}".getBytes(StandardCharsets.UTF_8);
        assertFalse(PrivyWebhookVerifier.verify(tampered, s.id(), s.ts(), s.sig(), SECRET));
    }

    @Test
    void wrongSecretFails() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        Signed s = sign(body, null, null);
        String other = "whsec_" + Base64.getEncoder().encodeToString(
                "different-secret-key-32bytes!!".getBytes(StandardCharsets.UTF_8));
        assertFalse(PrivyWebhookVerifier.verify(s.body(), s.id(), s.ts(), s.sig(), other));
    }

    @Test
    void staleTimestampFails() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        long old = Instant.now().getEpochSecond() - 3600;
        Signed s = sign(body, null, old);
        assertFalse(PrivyWebhookVerifier.verify(s.body(), s.id(), s.ts(), s.sig(), SECRET));
    }

    @Test
    void multipleSignaturesAnyMatch() throws Exception {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        Signed s = sign(body, null, null);
        String multi = "v1,invalidsig== " + s.sig() + " v1,anothersig==";
        assertTrue(PrivyWebhookVerifier.verify(s.body(), s.id(), s.ts(), multi, SECRET));
    }

    @Test
    void missingHeadersFail() {
        assertFalse(PrivyWebhookVerifier.verify(new byte[0], "", "", "", SECRET));
        assertFalse(PrivyWebhookVerifier.verify(new byte[0], "id", "ts", "", SECRET));
    }
}
