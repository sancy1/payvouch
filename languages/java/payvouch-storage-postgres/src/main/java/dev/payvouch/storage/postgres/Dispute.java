package dev.payvouch.storage.postgres;

import java.time.Instant;
import java.util.UUID;

/** A dispute record. */
public record Dispute(UUID disputeId, UUID tenantId, UUID operationId, String providerId,
                      long amountMinor, String currency, String reason, String state, Instant deadline) { }
