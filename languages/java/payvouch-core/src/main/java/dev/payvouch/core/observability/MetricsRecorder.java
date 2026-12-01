package dev.payvouch.core.observability;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.DoubleAdder;

/**
 * Minimal metrics recorder. Java has no System.Diagnostics.Metrics equivalent;
 * this provides the same counter/histogram semantics in-process. Swap for
 * Micrometer/OpenTelemetry in the service layer without changing call sites.
 */
public interface MetricsRecorder {
    void increment(String name, Map<String, String> tags);
    void record(String name, double value, Map<String, String> tags);

    /** In-memory implementation for tests and single-process use. */
    final class InMemory implements MetricsRecorder {
        public final Map<String, AtomicLong> counters = new ConcurrentHashMap<>();
        public final Map<String, DoubleAdder> histograms = new ConcurrentHashMap<>();

        @Override
        public void increment(String name, Map<String, String> tags) {
            counters.computeIfAbsent(name, k -> new AtomicLong()).incrementAndGet();
        }

        @Override
        public void record(String name, double value, Map<String, String> tags) {
            histograms.computeIfAbsent(name, k -> new DoubleAdder()).add(value);
        }
    }
}
