package dev.payvouch.storage.postgres;

import java.util.UUID;

/** A message published to a broker. OrderingKey is the per-operation ordering key. */
public record OutboxMessage(UUID tenantId, UUID operationId, long seq, String eventType,
                            String payloadJson, String orderingKey) { }
