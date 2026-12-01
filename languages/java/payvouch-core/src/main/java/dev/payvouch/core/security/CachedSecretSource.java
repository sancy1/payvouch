package dev.payvouch.core.security;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * Caches secrets for a short TTL so rotation is picked up without a restart.
 * Rotation hook: the underlying {@link SecretSource} is re-queried after the TTL expires;
 * a rotated value is picked up on the next call after expiry. For immediate rotation, use
 * {@link #invalidate()}.
 */
public final class CachedSecretSource implements SecretSource {
    private final SecretSource inner;
    private final Duration ttl;
    private final Supplier<Instant> clock;
    private final Map<String, CacheEntry> cache = new HashMap<>();

    private record CacheEntry(SecretString value, Instant expiresAt) { }

    public CachedSecretSource(SecretSource inner, Duration ttl) {
        this(inner, ttl, Instant::now);
    }

    public CachedSecretSource(SecretSource inner, Duration ttl, Supplier<Instant> clock) {
        this.inner = inner;
        this.ttl = ttl;
        this.clock = clock;
    }

    @Override
    public synchronized CompletableFuture<SecretString> get(String name) {
        CacheEntry entry = cache.get(name);
        if (entry != null && entry.expiresAt().isAfter(clock.get()))
            return CompletableFuture.completedFuture(entry.value());
        return inner.get(name).thenApply(value -> {
            synchronized (this) {
                cache.put(name, new CacheEntry(value, clock.get().plus(ttl)));
            }
            return value;
        });
    }

    /** Drops cached values so the next call re-reads the source (rotation hook). */
    public synchronized void invalidate() {
        cache.clear();
    }
}
