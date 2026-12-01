package dev.payvouch.storage.postgres;

import java.util.concurrent.CompletableFuture;

/** Application handler for outbox events. Must be idempotent (duplicates have no second effect). */
public interface OutboxHandler {
    CompletableFuture<Void> handle(OutboxEvent evt);
}
