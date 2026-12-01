package dev.payvouch.core.operations;

import java.util.UUID;

/** One provider call within an operation. Phase 1: exactly one attempt. */
public record Attempt(
        UUID operationId,
        UUID tenantId,
        int attemptNo,
        String providerId,
        String providerRequestRef,
        String providerRef,
        String dispatchState,
        long fencingToken,
        Integer leaseSeconds) {

    public Attempt(UUID operationId, UUID tenantId, int attemptNo, String providerId,
                   String providerRequestRef, String providerRef, String dispatchState,
                   long fencingToken) {
        this(operationId, tenantId, attemptNo, providerId, providerRequestRef, providerRef,
                dispatchState, fencingToken, null);
    }
}
