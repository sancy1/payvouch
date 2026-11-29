using System.Diagnostics.Metrics;

namespace PayVouch.Core.Observability;

/// <summary>
/// Payment observability (PV-45). Traces, metrics and alerts in payment language.
/// Telemetry failure must not fail payments: all recording is best-effort.
/// No personal data in spans: attribute allow-list enforced.
/// </summary>
public static class PaymentTelemetry
{
    public static readonly Meter Meter = new("PayVouch.Payments", "1.0.0");

    // Attribute allow-list: only these keys may appear in telemetry.
    public static readonly IReadOnlySet<string> AllowedAttributes = new HashSet<string>(StringComparer.Ordinal)
    {
        "tenant_id", "operation_id", "intent_id", "provider", "operation_type",
        "execution_state", "settlement_state", "dispute_state", "amount_minor",
        "currency", "attempt_no", "outcome", "decline_class", "error_code",
    };

    private static readonly Counter<long> OperationsTotal = Meter.CreateCounter<long>("payvouch.operations.total");
    private static readonly Counter<long> UnknownTotal = Meter.CreateCounter<long>("payvouch.operations.unknown.total");
    private static readonly Counter<long> DuplicatesSuppressed = Meter.CreateCounter<long>("payvouch.duplicates.suppressed.total");
    private static readonly Counter<long> WebhookLag = Meter.CreateCounter<long>("payvouch.webhook.lag.seconds");
    private static readonly Counter<long> ReconBreaks = Meter.CreateCounter<long>("payvouch.recon.breaks.total");
    private static readonly Histogram<double> OperationDuration = Meter.CreateHistogram<double>("payvouch.operation.duration.seconds");

    /// <summary>Records an operation outcome. Attributes are filtered to the allow-list.</summary>
    public static void RecordOperation(string operationType, string outcome, string? provider = null, string? tenantId = null, string? operationId = null)
    {
        try
        {
            var tags = BuildTags(("operation_type", operationType), ("outcome", outcome), ("provider", provider), ("tenant_id", tenantId), ("operation_id", operationId));
            OperationsTotal.Add(1, tags);
            if (outcome == "UNKNOWN") UnknownTotal.Add(1, tags);
        }
        catch { /* telemetry failure must not fail payments */ }
    }

    public static void RecordDuplicateSuppressed(string? tenantId = null)
    {
        try { DuplicatesSuppressed.Add(1, BuildTags(("tenant_id", tenantId))); } catch { }
    }

    public static void RecordWebhookLag(double seconds, string? tenantId = null)
    {
        try { WebhookLag.Add((long)seconds, BuildTags(("tenant_id", tenantId))); } catch { }
    }

    public static void RecordReconBreak(string classification, string? tenantId = null)
    {
        try { ReconBreaks.Add(1, BuildTags(("classification", classification), ("tenant_id", tenantId))); } catch { }
    }

    public static void RecordDuration(double seconds, string operationType, string? provider = null)
    {
        try { OperationDuration.Record(seconds, BuildTags(("operation_type", operationType), ("provider", provider))); } catch { }
    }

    private static KeyValuePair<string, object?>[] BuildTags(params (string Key, string? Value)[] pairs)
    {
        var tags = new List<KeyValuePair<string, object?>>();
        foreach (var (key, value) in pairs)
        {
            if (value is null) continue;
            if (!AllowedAttributes.Contains(key)) continue; // allow-list enforced
            tags.Add(new KeyValuePair<string, object?>(key, value));
        }
        return tags.ToArray();
    }
}

/// <summary>Alert and runbook starters (PV-45).</summary>
public static class AlertRules
{
    public sealed record AlertRule(string Name, string Metric, string Condition, string Severity, string Runbook);

    public static readonly IReadOnlyList<AlertRule> Rules = new[]
    {
        new AlertRule("unknown-payments-high", "payvouch.operations.unknown.total", "rate > 5/min", "HIGH", "docs/runbooks/unknown-payments.md"),
        new AlertRule("duplicates-suppressed-high", "payvouch.duplicates.suppressed.total", "rate > 100/min", "MEDIUM", "docs/runbooks/duplicates.md"),
        new AlertRule("webhook-lag-high", "payvouch.webhook.lag.seconds", "p95 > 60s", "HIGH", "docs/runbooks/webhook-lag.md"),
        new AlertRule("recon-breaks-open", "payvouch.recon.breaks.total", "count > 0", "HIGH", "docs/runbooks/recon-breaks.md"),
    };
}
