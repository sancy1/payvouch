package dev.payvouch.core.permits;

import java.time.Instant;
import java.util.UUID;

/** A single-use permit authorising one second attempt (specification/permit.md). */
public record Permit(
        UUID permitId,
        UUID tenantId,
        UUID operationId,
        byte[] intentDigest,
        long amountMinor,
        String currency,
        String providerId,
        PermitEvidenceKind evidenceKind,
        String evidenceRef,
        Instant expiresAt,
        Instant consumedAt,
        Instant revokedAt) {

    public boolean isOpen(Instant now) {
        return consumedAt == null && revokedAt == null && expiresAt.isAfter(now);
    }
}
