package dev.payvouch.storage.postgres;

import java.util.concurrent.CompletableFuture;

/**
 * Broker relay interface. Delivery is at-least-once: a relay may deliver a message more
 * than once; consumers must deduplicate (inbox). Implementations must not throw for
 * duplicate delivery; they throw only when the broker is unreachable.
 */
public interface OutboxRelay {
    CompletableFuture<Void> publish(OutboxMessage message);
}
