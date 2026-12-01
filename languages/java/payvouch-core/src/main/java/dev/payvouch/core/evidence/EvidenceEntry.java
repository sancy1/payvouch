package dev.payvouch.core.evidence;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/**
 * One hash-linked evidence entry (specification/evidence.md). Append-only.
 * entry_hash = SHA-256( UTF8(prev_hash) || UTF8(canonical_json(entry_without_hash)) ).
 */
public record EvidenceEntry(
        long seq,
        UUID tenantId,
        String eventType,
        int schemaVersion,
        Instant occurredAt,
        Instant recordedAt,
        String redactedPayload,
        String prevHash,
        String entryHash) {

    public static final String GENESIS_HASH =
            "0000000000000000000000000000000000000000000000000000000000000000";

    private static final DateTimeFormatter O_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSSxxx").withZone(ZoneOffset.UTC);

    /** Canonical JSON of the entry without entry_hash. Fixed field order, no whitespace. */
    public String canonicalWithoutHash() {
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"seq\":").append(seq)
          .append(",\"tenant_id\":\"").append(tenantId).append('"')
          .append(",\"event_type\":").append(jsonString(eventType))
          .append(",\"schema_version\":").append(schemaVersion)
          .append(",\"occurred_at\":").append(jsonString(O_FORMAT.format(occurredAt)))
          .append(",\"recorded_at\":").append(jsonString(O_FORMAT.format(recordedAt)))
          .append(",\"redacted_payload\":").append(redactedPayload)
          .append(",\"prev_hash\":\"").append(prevHash).append('"')
          .append('}');
        return sb.toString();
    }

    public static String computeHash(String prevHash, String canonicalWithoutHash) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest((prevHash + canonicalWithoutHash)
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(bytes);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public static EvidenceEntry create(
            long seq, UUID tenantId, String eventType, int schemaVersion,
            Instant occurredAt, Instant recordedAt,
            String redactedPayload, String prevHash) {
        // PostgreSQL timestamptz has microsecond precision; truncate so the hash survives a DB round-trip.
        occurredAt = occurredAt.truncatedTo(ChronoUnit.MICROS);
        recordedAt = recordedAt.truncatedTo(ChronoUnit.MICROS);
        EvidenceEntry draft = new EvidenceEntry(seq, tenantId, eventType, schemaVersion,
                occurredAt, recordedAt, redactedPayload, prevHash, "");
        String hash = computeHash(prevHash, draft.canonicalWithoutHash());
        return new EvidenceEntry(seq, tenantId, eventType, schemaVersion,
                occurredAt, recordedAt, redactedPayload, prevHash, hash);
    }

    private static String jsonString(String value) {
        StringBuilder sb = new StringBuilder(value.length() + 2);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
