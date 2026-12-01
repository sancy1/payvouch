package dev.payvouch.providers;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Payment-safe resilience pipeline (PV-11). JDK-only implementation of the same
 * ordering as the .NET Polly pipeline: rate limit → bulkhead → breaker → (retry) → timeout.
 *
 * Order: validate → reserve → policy → rate limit → bulkhead → breaker → retry → timeout → adapter → persist.
 * Identity and idempotency live OUTSIDE the pipeline (operation identity is created before).
 *
 * Write path: NO retry, NO hedging. A write retry requires an Execution Permit (P2.2-S1)
 * and goes through PermitStore, never through this pipeline.
 * Read path: retries and hedging are allowed (reads are idempotent).
 *
 * No configuration can enable write hedging: the write pipeline is built without
 * retry or hedging strategies, and there is no API to add them.
 */
public final class PaymentSafePipeline {
    private final ResilienceOptions options;
    private final FixedWindowRateLimiter writeLimiter;
    private final FixedWindowRateLimiter readLimiter;
    private final Semaphore writeBulkhead;
    private final Semaphore readBulkhead;
    private final CircuitBreaker writeBreaker;
    private final CircuitBreaker readBreaker;

    public PaymentSafePipeline(ResilienceOptions options) {
        this.options = options;
        this.writeLimiter = new FixedWindowRateLimiter(options.rateLimitWritesPerSecond(), Duration.ofSeconds(1));
        this.readLimiter = new FixedWindowRateLimiter(options.rateLimitReadsPerSecond(), Duration.ofSeconds(1));
        this.writeBulkhead = new Semaphore(options.maxConcurrentWrites(), true);
        this.readBulkhead = new Semaphore(options.maxConcurrentReads(), true);
        this.writeBreaker = new CircuitBreaker(options.breakerFailureThreshold(),
                options.breakerSamplingDuration(), options.breakerBreakDuration());
        this.readBreaker = new CircuitBreaker(options.breakerFailureThreshold(),
                options.breakerSamplingDuration(), options.breakerBreakDuration());
    }

    public PaymentSafePipeline() {
        this(ResilienceOptions.defaults());
    }

    /** Executes a write (initiate, capture, refund). Never retries, never hedges. */
    public <T> CompletableFuture<T> executeWrite(Supplier<CompletableFuture<T>> action) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                writeLimiter.acquire();
                writeBulkhead.acquire();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CompletionException(e);
            }
            try {
                writeBreaker.beforeCall();
                CompletableFuture<T> result = action.get()
                        .orTimeout(options.writeTimeout().toMillis(), TimeUnit.MILLISECONDS);
                try {
                    T value = result.join();
                    writeBreaker.onSuccess();
                    return value;
                } catch (CompletionException e) {
                    writeBreaker.onFailure();
                    throw e;
                }
            } finally {
                writeBulkhead.release();
            }
        });
    }

    /** Executes a read (status, resolve). Retries and is safe to hedge at the call site. */
    public <T> CompletableFuture<T> executeRead(Supplier<CompletableFuture<T>> action) {
        return CompletableFuture.supplyAsync(() -> {
            int attempts = 0;
            while (true) {
                try {
                    readLimiter.acquire();
                    readBulkhead.acquire();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new CompletionException(e);
                }
                try {
                    readBreaker.beforeCall();
                    CompletableFuture<T> result = action.get()
                            .orTimeout(options.readTimeout().toMillis(), TimeUnit.MILLISECONDS);
                    try {
                        T value = result.join();
                        readBreaker.onSuccess();
                        return value;
                    } catch (CompletionException e) {
                        readBreaker.onFailure();
                        attempts++;
                        if (attempts > options.readRetryMaxAttempts())
                            throw e;
                        sleepBackoff(attempts);
                    }
                } finally {
                    readBulkhead.release();
                }
            }
        });
    }

    private void sleepBackoff(int attempt) {
        long delayMs = options.readRetryBaseDelay().toMillis() * (1L << Math.min(attempt - 1, 10));
        try {
            Thread.sleep(delayMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
        }
    }

    /** Simple fixed-window rate limiter. */
    static final class FixedWindowRateLimiter {
        private final int permitsPerWindow;
        private final long windowNanos;
        private long windowStart;
        private int used;

        FixedWindowRateLimiter(int permitsPerWindow, Duration window) {
            this.permitsPerSecondCheck(permitsPerWindow);
            this.permitsPerWindow = permitsPerWindow;
            this.windowNanos = window.toNanos();
            this.windowStart = System.nanoTime();
        }

        private void permitsPerSecondCheck(int v) {
            if (v <= 0) throw new IllegalArgumentException("rate limit must be positive");
        }

        synchronized void acquire() throws InterruptedException {
            long now = System.nanoTime();
            if (now - windowStart >= windowNanos) {
                windowStart = now;
                used = 0;
            }
            while (used >= permitsPerWindow) {
                long waitNanos = windowNanos - (now - windowStart);
                long waitMs = Math.max(1, TimeUnit.NANOSECONDS.toMillis(waitNanos));
                TimeUnit.MILLISECONDS.sleep(waitMs);
                now = System.nanoTime();
                if (now - windowStart >= windowNanos) {
                    windowStart = now;
                    used = 0;
                }
            }
            used++;
        }
    }

    /** Minimal circuit breaker: opens when failure ratio >= 0.5 with minimum throughput. */
    static final class CircuitBreaker {
        private final int failureThreshold;
        private final long samplingNanos;
        private final long breakNanos;
        private final AtomicInteger calls = new AtomicInteger();
        private final AtomicInteger failures = new AtomicInteger();
        private volatile long windowStart;
        private volatile long openUntil;

        CircuitBreaker(int failureThreshold, Duration sampling, Duration breakDuration) {
            this.failureThreshold = failureThreshold;
            this.samplingNanos = sampling.toNanos();
            this.breakNanos = breakDuration.toNanos();
            this.windowStart = System.nanoTime();
        }

        void beforeCall() {
            long now = System.nanoTime();
            if (now < openUntil) throw new CircuitBreakerOpenException();
            if (now - windowStart >= samplingNanos) {
                windowStart = now;
                calls.set(0);
                failures.set(0);
            }
        }

        void onSuccess() {
            calls.incrementAndGet();
        }

        void onFailure() {
            int c = calls.incrementAndGet();
            int f = failures.incrementAndGet();
            if (c >= failureThreshold && (double) f / c >= 0.5)
                openUntil = System.nanoTime() + breakNanos;
        }
    }

    /** Thrown when the circuit breaker is open. */
    public static final class CircuitBreakerOpenException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public CircuitBreakerOpenException() {
            super("circuit breaker is open");
        }
    }
}
