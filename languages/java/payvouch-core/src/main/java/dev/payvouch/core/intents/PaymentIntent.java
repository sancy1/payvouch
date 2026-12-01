package dev.payvouch.core.intents;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.payvouch.core.money.Money;
import dev.payvouch.core.security.LogRedactor;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Versioned, immutable payment intent. Its canonical digest identifies exactly the instruction.
 * Any critical-field change produces a new version (see {@link #revise}).
 */
public final class PaymentIntent {
    public static final int CANON_VERSION = 1;
    private static final int MAX_PURPOSE_LENGTH = 256;
    private static final int MAX_METADATA_BYTES = 4096;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UUID intentId;
    private final int version;
    private final UUID tenantId;
    private final Money amount;
    private final String payerRef;
    private final String payeeRef;
    private final String purpose;
    private final List<String> methods;
    private final Instant expiresAt;
    private final IntentLimits limits;
    private final Map<String, JsonNode> metadata;

    public PaymentIntent(UUID intentId, int version, UUID tenantId, Money amount,
                         String payerRef, String payeeRef, String purpose,
                         List<String> methods, Instant expiresAt,
                         IntentLimits limits, Map<String, JsonNode> metadata) {
        if (version < 1) throw new IllegalArgumentException("Version must be positive.");
        if (amount.minorUnits() <= 0)
            throw new IllegalArgumentException("Payment amount must be positive.");
        if (purpose == null || purpose.isBlank() || purpose.length() > MAX_PURPOSE_LENGTH)
            throw new IllegalArgumentException("Purpose must be 1-" + MAX_PURPOSE_LENGTH + " characters.");
        if (methods.stream().anyMatch(m -> m == null || m.isBlank() || m.length() > 64))
            throw new IllegalArgumentException("Method codes must be 1-64 characters.");

        this.intentId = intentId;
        this.version = version;
        this.tenantId = tenantId;
        this.amount = amount;
        this.payerRef = Objects.requireNonNull(payerRef, "payerRef");
        this.payeeRef = Objects.requireNonNull(payeeRef, "payeeRef");
        this.purpose = purpose;
        this.methods = Collections.unmodifiableList(new ArrayList<>(methods));
        this.expiresAt = expiresAt;
        this.limits = limits;
        this.metadata = Collections.unmodifiableMap(new LinkedHashMap<>(metadata));

        screenForSensitiveData();
    }

    /** Creates version 1 of a new intent. */
    public static PaymentIntent create(UUID tenantId, Money amount, String payerRef, String payeeRef, String purpose,
                                       List<String> methods, Instant expiresAt,
                                       IntentLimits limits, Map<String, JsonNode> metadata) {
        return new PaymentIntent(uuidV7(), 1, tenantId, amount, payerRef, payeeRef, purpose,
                methods, expiresAt, limits, metadata == null ? Map.of() : metadata);
    }

    /** Returns a new version with the given critical fields changed; digest and version change. */
    public PaymentIntent revise(Money amount, String payerRef, String payeeRef, String purpose,
                                List<String> methods, Instant expiresAt, boolean clearExpiresAt,
                                IntentLimits limits, boolean clearLimits,
                                Map<String, JsonNode> metadata) {
        return new PaymentIntent(intentId, version + 1, tenantId,
                amount != null ? amount : this.amount,
                payerRef != null ? payerRef : this.payerRef,
                payeeRef != null ? payeeRef : this.payeeRef,
                purpose != null ? purpose : this.purpose,
                methods != null ? methods : this.methods,
                clearExpiresAt ? null : (expiresAt != null ? expiresAt : this.expiresAt),
                clearLimits ? null : (limits != null ? limits : this.limits),
                metadata != null ? metadata : this.metadata);
    }

    public UUID intentId() { return intentId; }
    public int version() { return version; }
    public UUID tenantId() { return tenantId; }
    public Money amount() { return amount; }
    public String payerRef() { return payerRef; }
    public String payeeRef() { return payeeRef; }
    public String purpose() { return purpose; }
    public List<String> methods() { return methods; }
    public Instant expiresAt() { return expiresAt; }
    public IntentLimits limits() { return limits; }
    public Map<String, JsonNode> metadata() { return metadata; }

    /** Canonical JSON per RFC 8785 (canonVersion 1). */
    public String toCanonicalJson() {
        StringBuilder sb = new StringBuilder(512);
        sb.append("{\"amount\":{\"amountMinor\":");
        CanonicalJson.writeString(sb, Long.toString(amount.minorUnits()));
        sb.append(",\"currency\":");
        CanonicalJson.writeString(sb, amount.currency().code());
        sb.append("},\"expiresAt\":");
        if (expiresAt == null) sb.append("null");
        else CanonicalJson.writeString(sb, formatTimestamp(expiresAt));
        sb.append(",\"intentId\":");
        CanonicalJson.writeString(sb, intentId.toString());
        sb.append(",\"limits\":");
        if (limits == null) sb.append("null");
        else {
            sb.append("{\"maxCaptures\":");
            sb.append(limits.maxCaptures() != null ? limits.maxCaptures().toString() : "null");
            sb.append('}');
        }
        sb.append(",\"metadata\":{");
        List<String> keys = new ArrayList<>(metadata.keySet());
        Collections.sort(keys);
        boolean firstMeta = true;
        for (String key : keys) {
            if (!firstMeta) sb.append(',');
            firstMeta = false;
            CanonicalJson.writeString(sb, key);
            sb.append(':');
            sb.append(CanonicalJson.write(metadata.get(key)));
        }
        sb.append("},\"methods\":[");
        for (int i = 0; i < methods.size(); i++) {
            if (i > 0) sb.append(',');
            CanonicalJson.writeString(sb, methods.get(i));
        }
        sb.append("],\"payee\":{\"ref\":");
        CanonicalJson.writeString(sb, payeeRef);
        sb.append("},\"payer\":{\"ref\":");
        CanonicalJson.writeString(sb, payerRef);
        sb.append("},\"purpose\":");
        CanonicalJson.writeString(sb, purpose);
        sb.append(",\"tenantId\":");
        CanonicalJson.writeString(sb, tenantId.toString());
        sb.append(",\"version\":").append(version);
        sb.append('}');
        return sb.toString();
    }

    /** Lowercase hex SHA-256 of the canonical bytes. */
    public String digest() {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256")
                    .digest(toCanonicalJson().getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String formatTimestamp(Instant value) {
        // RFC 3339 with trimmed fractional seconds, matching the C# reference format.
        String base = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
                .withZone(ZoneOffset.UTC).format(value);
        int nanos = value.getNano();
        if (nanos == 0) return base + "Z";
        String frac = String.format("%09d", nanos).replaceAll("0+$", "");
        return base + "." + frac + "Z";
    }

    private void screenForSensitiveData() {
        String canonical = toCanonicalJson();
        if (canonical.getBytes(StandardCharsets.UTF_8).length > MAX_METADATA_BYTES + 2048)
            throw new IllegalArgumentException("Intent exceeds size limits.");
        if (canonicalMetadataSize() > MAX_METADATA_BYTES)
            throw new IllegalArgumentException("Metadata exceeds 4 KB canonical limit.");
        // Card numbers and key prefixes must never appear in purpose or metadata.
        if (!LogRedactor.redact(purpose).equals(purpose))
            throw new IllegalArgumentException("Purpose contains sensitive data.");
        for (Map.Entry<String, JsonNode> kv : metadata.entrySet()) {
            String rendered = kv.getValue().toString();
            if (!LogRedactor.redact(rendered).equals(rendered))
                throw new IllegalArgumentException("Metadata key '" + kv.getKey() + "' contains sensitive data.");
        }
    }

    private int canonicalMetadataSize() {
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        List<String> keys = new ArrayList<>(metadata.keySet());
        Collections.sort(keys);
        boolean first = true;
        for (String key : keys) {
            if (!first) sb.append(',');
            first = false;
            CanonicalJson.writeString(sb, key);
            sb.append(':');
            sb.append(CanonicalJson.write(metadata.get(key)));
        }
        sb.append('}');
        return sb.toString().getBytes(StandardCharsets.UTF_8).length;
    }

    /** UUIDv7: millisecond timestamp + random bits (RFC 9562). */
    static UUID uuidV7() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        long ms = System.currentTimeMillis();
        bytes[0] = (byte) (ms >>> 40);
        bytes[1] = (byte) (ms >>> 32);
        bytes[2] = (byte) (ms >>> 24);
        bytes[3] = (byte) (ms >>> 16);
        bytes[4] = (byte) (ms >>> 8);
        bytes[5] = (byte) ms;
        bytes[6] = (byte) ((bytes[6] & 0x0F) | 0x70); // version 7
        bytes[8] = (byte) ((bytes[8] & 0x3F) | 0x80); // variant 10
        long msb = 0, lsb = 0;
        for (int i = 0; i < 8; i++) msb = (msb << 8) | (bytes[i] & 0xFF);
        for (int i = 8; i < 16; i++) lsb = (lsb << 8) | (bytes[i] & 0xFF);
        return new UUID(msb, lsb);
    }
}
