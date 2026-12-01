package dev.payvouch.core.operations;

import dev.payvouch.core.ExecutionState;
import java.util.UUID;

/** One logical money movement. Identity is created before any provider call (INV-1). */
public record Operation(
        UUID operationId,
        PublicRef publicRef,
        UUID tenantId,
        UUID intentId,
        int intentVersion,
        ExecutionState state) { }
