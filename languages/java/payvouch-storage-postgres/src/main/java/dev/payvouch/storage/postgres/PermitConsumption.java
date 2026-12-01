package dev.payvouch.storage.postgres;

import java.util.UUID;

/** Result of consuming an execution permit: the new attempt identity. */
public record PermitConsumption(UUID permitId, UUID operationId, int attemptNo, long fencingToken) { }
