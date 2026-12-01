package dev.payvouch.storage.postgres;

import dev.payvouch.core.operations.PublicRef;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** An unresolved (UNKNOWN) operation with age, value and owner. */
public record UnresolvedOperation(UUID operationId, PublicRef publicRef, UUID tenantId,
                                  long amountMinor, String currency, Duration age, Instant createdAt) { }
