package dev.payvouch.storage.postgres;

import dev.payvouch.core.operations.PublicRef;
import java.util.UUID;

/** Result of an idempotency reservation. */
public record ReservationResult(ReservationKind kind, UUID operationId, PublicRef publicRef) { }
