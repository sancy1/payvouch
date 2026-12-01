package dev.payvouch.core.evidence;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/** A signed checkpoint anchoring the chain head outside the database. */
public record Checkpoint(
        UUID tenantId,
        long seq,
        String headHash,
        Instant signedAt,
        String signerId,
        String signature) {

    private static final DateTimeFormatter O_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSSxxx").withZone(ZoneOffset.UTC);

    public String canonical() {
        StringBuilder sb = new StringBuilder(160);
        sb.append("{\"tenant_id\":\"").append(tenantId).append('"')
          .append(",\"seq\":").append(seq)
          .append(",\"head_hash\":\"").append(headHash).append('"')
          .append(",\"signed_at\":\"").append(O_FORMAT.format(signedAt)).append('"')
          .append(",\"key_id\":\"").append(signerId).append('"')
          .append('}');
        return sb.toString();
    }
}
