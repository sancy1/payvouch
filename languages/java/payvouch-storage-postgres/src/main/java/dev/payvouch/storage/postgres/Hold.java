package dev.payvouch.storage.postgres;

import java.time.Instant;
import java.util.UUID;

/** A balance hold. */
public record Hold(UUID holdId, UUID tenantId, UUID accountId, UUID operationId,
                   long amountMinor, String currency, String state, Instant expiresAt) { }
