package dev.payvouch.storage.postgres;

import dev.payvouch.core.declines.DeclineClassifier;
import dev.payvouch.core.declines.DeclineDecision;
import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Retry budget store (PV-12). A budget bounds the number of retry attempts for an
 * operation within a window. Consumption is atomic; the budget is never exceeded
 * under concurrency. Every decision is audited in the evidence log.
 */
public final class RetryBudgetStore {
    /** Conservative defaults (specification/budget.md, 2026-11-29). */
    public static final int DEFAULT_MAX_ATTEMPTS = 3;
    public static final Duration DEFAULT_WINDOW = Duration.ofHours(24);

    private final DataSource dataSource;
    private final String connectionString;
    private final PostgresEvidenceLog evidence;

    public RetryBudgetStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
        this.evidence = new PostgresEvidenceLog(dataSource);
    }

    public RetryBudgetStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
        this.evidence = new PostgresEvidenceLog(connectionString);
    }

    /**
     * Attempts to consume one retry from the budget. Returns true if consumed.
     * Resets the window if it has elapsed. Audits the decision.
     */
    public CompletableFuture<Boolean> tryConsume(TenantContext tenant, UUID operationId,
                                                 int maxAttempts, Duration window) {
        int max = maxAttempts > 0 ? maxAttempts : DEFAULT_MAX_ATTEMPTS;
        Duration w = window != null ? window : DEFAULT_WINDOW;
        double windowSeconds = w.toMillis() / 1000.0;
        return consumeBudget(tenant, operationId, max, windowSeconds)
                .thenCompose(consumed -> evidence.append(tenant,
                        consumed ? "retry_budget.consumed" : "retry_budget.exhausted",
                        "{\"operation_id\":\"" + operationId + "\",\"max_attempts\":" + max + "}",
                        null)
                        .thenApply(x -> consumed));
    }

    public CompletableFuture<Boolean> tryConsume(TenantContext tenant, UUID operationId) {
        return tryConsume(tenant, operationId, DEFAULT_MAX_ATTEMPTS, DEFAULT_WINDOW);
    }

    private CompletableFuture<Boolean> consumeBudget(TenantContext tenant, UUID operationId,
                                                     int maxAttempts, double windowSeconds) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    // Ensure the budget row exists.
                    try (PreparedStatement ensure = c.prepareStatement(
                            "INSERT INTO retry_budget (tenant_id, operation_id, attempts_used, max_attempts, window_start) "
                                    + "VALUES (?, ?, 0, ?, now()) ON CONFLICT (tenant_id, operation_id) DO NOTHING")) {
                        ensure.setObject(1, tenant.tenantId());
                        ensure.setObject(2, operationId);
                        ensure.setInt(3, maxAttempts);
                        ensure.executeUpdate();
                    }

                    // Reset window if elapsed, then consume atomically.
                    int affected;
                    try (PreparedStatement consume = c.prepareStatement(
                            "UPDATE retry_budget "
                                    + "SET attempts_used = CASE WHEN window_start + make_interval(secs => ?) < now() THEN 1 ELSE attempts_used + 1 END, "
                                    + "    window_start = CASE WHEN window_start + make_interval(secs => ?) < now() THEN now() ELSE window_start END, "
                                    + "    max_attempts = ?, "
                                    + "    updated_at = now() "
                                    + "WHERE tenant_id=? AND operation_id=? "
                                    + "  AND (window_start + make_interval(secs => ?) < now() OR attempts_used < max_attempts)")) {
                        consume.setDouble(1, windowSeconds);
                        consume.setDouble(2, windowSeconds);
                        consume.setInt(3, maxAttempts);
                        consume.setObject(4, tenant.tenantId());
                        consume.setObject(5, operationId);
                        consume.setDouble(6, windowSeconds);
                        affected = consume.executeUpdate();
                    }
                    c.commit();
                    return affected == 1;
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("retry budget consume failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("retry budget consume failed", e);
            }
        });
    }

    /** Decides whether a decline may be retried, consuming budget if so. Audits the decision. */
    public CompletableFuture<RetryDecision> decide(TenantContext tenant, UUID operationId,
                                                   String providerCode, String providerMessage,
                                                   int maxAttempts, Duration window) {
        int max = maxAttempts > 0 ? maxAttempts : DEFAULT_MAX_ATTEMPTS;
        Duration w = window != null ? window : DEFAULT_WINDOW;
        DeclineDecision classification = DeclineClassifier.classify(providerCode, providerMessage);
        if (!classification.mayRetry()) {
            return evidence.append(tenant, "decline.decision",
                    "{\"operation_id\":\"" + operationId + "\",\"class\":\"" + classification.clazz()
                            + "\",\"may_retry\":false,\"reason\":\"" + escapeJson(classification.reason()) + "\"}",
                    null)
                    .thenApply(x -> new RetryDecision(false, classification,
                            "decline class does not allow retry"));
        }

        return tryConsume(tenant, operationId, max, w)
                .thenCompose(consumed -> evidence.append(tenant, "decline.decision",
                        "{\"operation_id\":\"" + operationId + "\",\"class\":\"" + classification.clazz()
                                + "\",\"may_retry\":" + consumed
                                + ",\"reason\":\"" + escapeJson(classification.reason()) + "\"}",
                        null)
                        .thenApply(x -> new RetryDecision(consumed, classification,
                                consumed ? "retry scheduled within budget" : "retry budget exhausted")));
    }

    public CompletableFuture<RetryDecision> decide(TenantContext tenant, UUID operationId,
                                                   String providerCode, String providerMessage) {
        return decide(tenant, operationId, providerCode, providerMessage,
                DEFAULT_MAX_ATTEMPTS, DEFAULT_WINDOW);
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        return sb.toString();
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
