package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.providers.PaymentSafePipeline;
import dev.payvouch.providers.ResilienceOptions;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** T-P2.3-S2-U/I/S: payment-safe resilience pipeline. */
class PaymentSafePipelineTest {

    private static ResilienceOptions options(int breakerThreshold, int maxWrites,
                                             int rateLimitWrites, int readMaxAttempts,
                                             Duration readBaseDelay) {
        return new ResilienceOptions(maxWrites, 64, rateLimitWrites, 200,
                breakerThreshold, Duration.ofSeconds(10), Duration.ofMillis(600),
                readMaxAttempts, readBaseDelay, Duration.ofSeconds(10), Duration.ofSeconds(5));
    }

    @Test
    void writeNeverRetriesOnFailure() {
        PaymentSafePipeline pipeline = new PaymentSafePipeline(options(100, 32, 50, 3, Duration.ofMillis(1)));
        AtomicInteger calls = new AtomicInteger();
        assertThrows(CompletionException.class, () -> pipeline.executeWrite(() -> {
            calls.incrementAndGet();
            return CompletableFuture.failedFuture(new IllegalStateException("provider error"));
        }).join());
        assertEquals(1, calls.get()); // no retry, no hedging
    }

    @Test
    void readRetriesOnFailure() {
        PaymentSafePipeline pipeline = new PaymentSafePipeline(options(100, 32, 50, 3, Duration.ofMillis(1)));
        AtomicInteger calls = new AtomicInteger();
        Integer result = pipeline.executeRead(() -> {
            int c = calls.incrementAndGet();
            if (c < 3) return CompletableFuture.failedFuture(new IllegalStateException("transient"));
            return CompletableFuture.completedFuture(42);
        }).join();
        assertEquals(42, result);
        assertEquals(3, calls.get());
    }

    @Test
    void breakerOpensAndRecovers() throws Exception {
        PaymentSafePipeline pipeline = new PaymentSafePipeline(options(2, 32, 50, 3, Duration.ofMillis(1)));
        AtomicInteger calls = new AtomicInteger();
        // Trip the breaker with 2 failures.
        for (int i = 0; i < 2; i++) {
            assertThrows(CompletionException.class, () -> pipeline.executeWrite(() -> {
                calls.incrementAndGet();
                return CompletableFuture.failedFuture(new IllegalStateException("fail"));
            }).join());
        }
        // Breaker is open: next call fails fast without invoking the action.
        int before = calls.get();
        assertThrows(CompletionException.class, () -> pipeline.executeWrite(() -> {
            calls.incrementAndGet();
            return CompletableFuture.completedFuture(1);
        }).join());
        assertEquals(before, calls.get());

        // After break duration, the breaker half-opens and recovers.
        Thread.sleep(700);
        Integer recovered = pipeline.executeWrite(() -> CompletableFuture.completedFuture(7)).join();
        assertEquals(7, recovered);
    }

    @Test
    void brownoutBoundedQueuesNoRetryStorm() throws Exception {
        PaymentSafePipeline pipeline = new PaymentSafePipeline(options(100, 50, 1000, 3, Duration.ofMillis(1)));
        AtomicInteger calls = new AtomicInteger();
        List<CompletableFuture<Void>> tasks = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            tasks.add(CompletableFuture.runAsync(() -> {
                try {
                    pipeline.executeWrite(() -> {
                        calls.incrementAndGet();
                        return CompletableFuture.failedFuture(new IllegalStateException("fail"));
                    }).join();
                } catch (CompletionException ignored) { }
            }));
        }
        CompletableFuture.allOf(tasks.toArray(new CompletableFuture<?>[0])).join();
        // Each write attempted exactly once: no retry storm.
        assertEquals(50, calls.get());
    }

    @Test
    void noConfigurationCanEnableWriteHedging() {
        // The write pipeline is built without retry or hedging strategies; there is no
        // public API to add them. This test documents the invariant.
        PaymentSafePipeline pipeline = new PaymentSafePipeline();
        Method writeMethod = null;
        for (Method m : PaymentSafePipeline.class.getDeclaredMethods())
            if (m.getName().equals("executeWrite")) writeMethod = m;
        assertNotNull(writeMethod);
        // No hedging-related public members exist.
        for (Method m : PaymentSafePipeline.class.getDeclaredMethods())
            assertTrue(!m.getName().toLowerCase().contains("hedge"));
    }
}
