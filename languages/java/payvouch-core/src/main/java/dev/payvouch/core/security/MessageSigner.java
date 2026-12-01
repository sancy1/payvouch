package dev.payvouch.core.security;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.payvouch.core.intents.CanonicalJson;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Canonical form with nonce and timestamp for PayVouch's own messages (PV-37).
 * Provider webhooks keep the provider's own scheme (constraint).
 */
public final class MessageSigner {
    private MessageSigner() { }

    /** Builds the canonical form: sorted-key JSON of {nonce, timestamp, payload}. */
    public static String canonical(String nonce, long timestampUnixMs, String payloadJson) {
        JsonNode payload = CanonicalJson.parse(payloadJson);
        ObjectNode node = CanonicalJson.objectNode();
        node.put("nonce", nonce);
        node.set("payload", payload);
        node.put("timestamp", timestampUnixMs);
        return canonicalize(node);
    }

    /** Canonical JSON with recursively sorted object keys (JCS-compatible). */
    private static String canonicalize(JsonNode node) {
        return CanonicalJson.write(node);
    }

    public static String sign(String nonce, long timestampUnixMs, String payloadJson, byte[] key) {
        String canonical = canonical(nonce, timestampUnixMs, payloadJson);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            byte[] hash = mac.doFinal(canonical.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(hash);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static SignedMessage create(String payloadJson, byte[] key) {
        return create(payloadJson, key, null, null);
    }

    public static SignedMessage create(String payloadJson, byte[] key, String nonce, Long timestampUnixMs) {
        String n = nonce != null ? nonce : UUID.randomUUID().toString().replace("-", "");
        long ts = timestampUnixMs != null ? timestampUnixMs : Instant.now().toEpochMilli();
        String signature = sign(n, ts, payloadJson, key);
        return new SignedMessage(n, ts, payloadJson, signature);
    }

    /** Verifies the signature. Returns false on alteration. */
    public static boolean verify(SignedMessage message, byte[] key) {
        String expected = sign(message.nonce(), message.timestampUnixMs(), message.payloadJson(), key);
        return MessageDigestIsEqual(expected, message.signature());
    }

    private static boolean MessageDigestIsEqual(String a, String b) {
        byte[] ba = a.getBytes(StandardCharsets.UTF_8);
        byte[] bb = b.getBytes(StandardCharsets.UTF_8);
        if (ba.length != bb.length) return false;
        int diff = 0;
        for (int i = 0; i < ba.length; i++) diff |= ba[i] ^ bb[i];
        return diff == 0;
    }
}
