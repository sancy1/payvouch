package dev.payvouch.storage.postgres;

import java.util.UUID;

/** A refund record. */
public record Refund(UUID refundId, UUID tenantId, UUID operationId, UUID originalOperationId,
                     long amountMinor, String currency, String state, String providerRef) { }
