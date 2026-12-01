package dev.payvouch.core.security;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Velocity limiter: max requests per window per key. */
public final class VelocityLimiter {
    private final Map<String, Deque<Instant>> requests = new ConcurrentHashMap<>();
    private final int maxRequests;
    private final Duration window;

    public VelocityLimiter(int maxRequests, Duration window) {
        this.maxRequests = maxRequests;
        this.window = window;
    }

    /** Checks if a request is allowed. Returns true if under limit. */
    public boolean isAllowed(String key, Instant now) {
        Deque<Instant> queue = requests.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (queue) {
            while (!queue.isEmpty() && now.isAfter(queue.peekFirst().plus(window))) queue.pollFirst();
            if (queue.size() >= maxRequests) return false;
            queue.addLast(now);
            return true;
        }
    }
}
