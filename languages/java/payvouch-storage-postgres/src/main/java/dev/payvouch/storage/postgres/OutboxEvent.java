package dev.payvouch.storage.postgres;

import java.util.UUID;

/** One outbox event delivered to the application handler. */
public record OutboxEvent(UUID tenantId, UUID operationId, long seq, String eventType, String payloadJson) { }
