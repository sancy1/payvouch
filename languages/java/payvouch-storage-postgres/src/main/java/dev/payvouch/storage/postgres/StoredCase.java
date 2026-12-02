package dev.payvouch.storage.postgres;

import java.time.Instant;
import java.util.UUID;

/** A stored case with its append-only event timeline. */
public record StoredCase(UUID caseId, UUID tenantId, UUID operationId, String caseType,
                         String status, Instant deadline, Instant openedAt) { }
