package dev.payvouch.core.idempotency;

import dev.payvouch.core.intents.CanonicalJson;
import dev.payvouch.core.intents.PaymentIntent;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Fingerprint = lowercase hex SHA-256 of canonical request bytes (JCS rules),
 * covering the operation type and all request fields that affect the money movement.
 */
public final class IdempotencyFingerprint {
    private IdempotencyFingerprint() { }

    public static String compute(String canonicalRequestJson) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256")
                    .digest(canonicalRequestJson.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Builds the canonical request form covering every field that affects the money movement
     * (amount, currency, payer, payee, purpose, methods, tenant, op, idemKey) and returns its
     * fingerprint. Generated identifiers (intentId, version) are deliberately excluded so that
     * resubmitting the same request replays instead of mismatching.
     */
    public static String forIntent(String op, PaymentIntent intent, String idemKey) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("{\"amount\":{\"amountMinor\":");
        CanonicalJson.writeString(sb, Long.toString(intent.amount().minorUnits()));
        sb.append(",\"currency\":");
        CanonicalJson.writeString(sb, intent.amount().currency().code());
        sb.append("},\"idemKey\":");
        CanonicalJson.writeString(sb, idemKey);
        sb.append(",\"methods\":[");
        List<String> methods = new ArrayList<>(intent.methods());
        Collections.sort(methods);
        for (int i = 0; i < methods.size(); i++) {
            if (i > 0) sb.append(',');
            CanonicalJson.writeString(sb, methods.get(i));
        }
        sb.append("],\"op\":");
        CanonicalJson.writeString(sb, op);
        sb.append(",\"payeeRef\":");
        CanonicalJson.writeString(sb, intent.payeeRef());
        sb.append(",\"payerRef\":");
        CanonicalJson.writeString(sb, intent.payerRef());
        sb.append(",\"purpose\":");
        CanonicalJson.writeString(sb, intent.purpose());
        sb.append(",\"tenantId\":");
        CanonicalJson.writeString(sb, intent.tenantId().toString());
        sb.append('}');
        return compute(sb.toString());
    }
}
