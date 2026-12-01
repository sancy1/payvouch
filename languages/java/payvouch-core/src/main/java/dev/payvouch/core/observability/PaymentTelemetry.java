package dev.payvouch.core.observability;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Payment observability (PV-45). Traces, metrics and alerts in payment language.
 * Telemetry failure must not fail payments: all recording is best-effort.
 * No personal data in spans: attribute allow-list enforced.
 */
public final class PaymentTelemetry {
    // Attribute allow-list: only these keys may appear in telemetry.
    public static final Set<String> ALLOWED_ATTRIBUTES = Set.of(
            "tenant_id", "operation_id", "intent_id", "provider", "operation_type",
            "execution_state", "settlement_state", "dispute_state", "amount_minor",
            "currency", "attempt_no", "outcome", "decline_class", "error_code");

    private static volatile MetricsRecorder recorder = new MetricsRecorder.InMemory();

    private PaymentTelemetry() { }

    public static void setRecorder(MetricsRecorder r) { recorder = r; }
    public static MetricsRecorder recorder() { return recorder; }

    /** Records an operation outcome. Attributes are filtered to the allow-list. */
    public static void recordOperation(String operationType, String outcome,
                                       String provider, String tenantId, String operationId) {
        try {
            Map<String, String> tags = buildTags(
                    pair("operation_type", operationType), pair("outcome", outcome),
                    pair("provider", provider), pair("tenant_id", tenantId),
                    pair("operation_id", operationId));
            recorder.increment("payvouch.operations.total", tags);
            if ("UNKNOWN".equals(outcome)) recorder.increment("payvouch.operations.unknown.total", tags);
        } catch (Throwable ignored) { /* telemetry failure must not fail payments */ }
    }

    public static void recordDuplicateSuppressed(String tenantId) {
        try { recorder.increment("payvouch.duplicates.suppressed.total", buildTags(pair("tenant_id", tenantId))); }
        catch (Throwable ignored) { }
    }

    public static void recordWebhookLag(double seconds, String tenantId) {
        try { recorder.increment("payvouch.webhook.lag.seconds", buildTags(pair("tenant_id", tenantId))); }
        catch (Throwable ignored) { }
    }

    public static void recordReconBreak(String classification, String tenantId) {
        try {
            recorder.increment("payvouch.recon.breaks.total",
                    buildTags(pair("classification", classification), pair("tenant_id", tenantId)));
        } catch (Throwable ignored) { }
    }

    public static void recordDuration(double seconds, String operationType, String provider) {
        try {
            recorder.record("payvouch.operation.duration.seconds", seconds,
                    buildTags(pair("operation_type", operationType), pair("provider", provider)));
        } catch (Throwable ignored) { }
    }

    private static Map.Entry<String, String> pair(String key, String value) {
        return Map.entry(key, value);
    }

    @SafeVarargs
    private static Map<String, String> buildTags(Map.Entry<String, String>... pairs) {
        Map<String, String> tags = new HashMap<>();
        for (Map.Entry<String, String> e : pairs) {
            if (e.getValue() == null) continue;
            if (!ALLOWED_ATTRIBUTES.contains(e.getKey())) continue; // allow-list enforced
            tags.put(e.getKey(), e.getValue());
        }
        return tags;
    }
}
