package dev.payvouch.core.observability;

import java.util.List;

/** Alert and runbook starters (PV-45). */
public final class AlertRules {
    private AlertRules() { }

    /** An alert rule. */
    public record AlertRule(String name, String metric, String condition, String severity, String runbook) { }

    public static final List<AlertRule> RULES = List.of(
            new AlertRule("unknown-payments-high", "payvouch.operations.unknown.total", "rate > 5/min", "HIGH", "docs/runbooks/unknown-payments.md"),
            new AlertRule("duplicates-suppressed-high", "payvouch.duplicates.suppressed.total", "rate > 100/min", "MEDIUM", "docs/runbooks/duplicates.md"),
            new AlertRule("webhook-lag-high", "payvouch.webhook.lag.seconds", "p95 > 60s", "HIGH", "docs/runbooks/webhook-lag.md"),
            new AlertRule("recon-breaks-open", "payvouch.recon.breaks.total", "count > 0", "HIGH", "docs/runbooks/recon-breaks.md"));
}
