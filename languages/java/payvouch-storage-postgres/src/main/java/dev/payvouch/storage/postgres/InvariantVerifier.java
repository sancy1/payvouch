package dev.payvouch.storage.postgres;

import dev.payvouch.core.invariants.InvariantViolation;
import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Scheduled invariant verifier (PV-14). Runs registered rules against the database,
 * opens a case and freezes the affected flow on breach. Unfreeze is audited.
 */
public final class InvariantVerifier {
    private final DataSource dataSource;
    private final String connectionString;

    public InvariantVerifier(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public InvariantVerifier(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /** Built-in rules as SQL checks, scoped to a tenant. Each returns violations. */
    public List<SqlInvariantRule> defaultRules() {
        return List.of(
                new SqlInvariantRule("ledger.unbalanced", "CRITICAL",
                        "SELECT j.tenant_id::text, j.journal_id::text, c.currency, c.total "
                                + "FROM ledger_journal j "
                                + "JOIN LATERAL ("
                                + "  SELECT currency, SUM(amount_minor) AS total FROM ledger_line "
                                + "  WHERE tenant_id=j.tenant_id AND journal_id=j.journal_id GROUP BY currency "
                                + "  HAVING SUM(amount_minor) <> 0"
                                + ") c ON true "
                                + "WHERE j.tenant_id=?"),
                new SqlInvariantRule("refund.exceeds_capture", "CRITICAL",
                        "SELECT r.tenant_id::text, r.original_operation_id::text, SUM(r.amount_minor)::text "
                                + "FROM refund r "
                                + "JOIN operation o ON o.tenant_id=r.tenant_id AND o.operation_id=r.original_operation_id "
                                + "JOIN payment_intent pi ON pi.tenant_id=o.tenant_id AND pi.intent_id=o.intent_id AND pi.version=o.intent_version "
                                + "WHERE r.state IN ('PENDING','UNKNOWN','SUCCEEDED') AND r.tenant_id=? "
                                + "GROUP BY r.tenant_id, r.original_operation_id, pi.amount_minor "
                                + "HAVING SUM(r.amount_minor) > pi.amount_minor"),
                new SqlInvariantRule("balance.negative_restricted", "HIGH",
                        "SELECT tenant_id::text, account_id::text, currency, (settled - pending - reserved)::text "
                                + "FROM balance_projection "
                                + "WHERE settled - pending - reserved < 0 AND tenant_id=?"));
    }

    /** Runs all rules; opens a case and freezes the flow for each violation. */
    public CompletableFuture<Integer> verify(TenantContext tenant) {
        List<SqlInvariantRule> rules = defaultRules();
        CompletableFuture<List<InvariantViolation>> all = CompletableFuture.completedFuture(new ArrayList<>());
        for (SqlInvariantRule rule : rules) {
            all = all.thenCombine(rule.check(tenant), (acc, v) -> {
                acc.addAll(v);
                return acc;
            });
        }
        return all.thenCompose(violations -> {
            CompletableFuture<Integer> chain = CompletableFuture.completedFuture(0);
            for (InvariantViolation v : violations) {
                chain = chain.thenCompose(count -> openCaseAndFreeze(tenant, v).thenApply(x -> count + 1));
            }
            return chain;
        });
    }

    private CompletableFuture<Void> openCaseAndFreeze(TenantContext tenant, InvariantViolation v) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    UUID caseId = UUID.randomUUID();
                    try (PreparedStatement cmd = c.prepareStatement(
                            "INSERT INTO invariant_case (tenant_id, case_id, rule, severity, state, evidence) "
                                    + "VALUES (?, ?, ?, ?, 'OPEN', ?::jsonb)")) {
                        cmd.setObject(1, tenant.tenantId());
                        cmd.setObject(2, caseId);
                        cmd.setString(3, v.rule());
                        cmd.setString(4, v.severity());
                        cmd.setString(5, "{\"subject\":\"" + escapeJson(v.subject())
                                + "\",\"detail\":\"" + escapeJson(v.detail()) + "\"}");
                        cmd.executeUpdate();
                    }

                    // Freeze the affected flow (tenant scope for ledger/balance; operation scope for refunds).
                    String scope = v.rule().startsWith("refund.") ? "operation" : "tenant";
                    UUID scopeId = null;
                    if ("operation".equals(scope)) {
                        try {
                            scopeId = UUID.fromString(v.subject());
                        } catch (IllegalArgumentException ignored) { }
                    }
                    try (PreparedStatement f = c.prepareStatement(
                            "INSERT INTO flow_freeze (tenant_id, freeze_id, scope, scope_id, reason, state) "
                                    + "VALUES (?, ?, ?, ?, ?, 'ACTIVE')")) {
                        f.setObject(1, tenant.tenantId());
                        f.setObject(2, UUID.randomUUID());
                        f.setString(3, scope);
                        if (scopeId != null) f.setObject(4, scopeId);
                        else f.setNull(4, java.sql.Types.OTHER);
                        f.setString(5, "invariant breach: " + v.rule());
                        f.executeUpdate();
                    }

                    c.commit();
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("open case and freeze failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("open case and freeze failed", e);
            }
        });
    }

    /** Lifts a freeze. Audited (lifted_by recorded). */
    public CompletableFuture<Boolean> unfreeze(TenantContext tenant, UUID freezeId, String liftedBy) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE flow_freeze SET state='LIFTED', lifted_at=now(), lifted_by=? "
                                 + "WHERE tenant_id=? AND freeze_id=? AND state='ACTIVE'")) {
                ps.setString(1, liftedBy);
                ps.setObject(2, tenant.tenantId());
                ps.setObject(3, freezeId);
                return ps.executeUpdate() == 1;
            } catch (SQLException e) {
                throw new IllegalStateException("unfreeze failed", e);
            }
        });
    }

    public CompletableFuture<Boolean> isFrozen(TenantContext tenant, String scope, UUID scopeId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT 1 FROM flow_freeze WHERE tenant_id=? AND state='ACTIVE' "
                                 + "AND (scope='tenant' OR (scope=? AND scope_id=?)) LIMIT 1")) {
                ps.setObject(1, tenant.tenantId());
                ps.setString(2, scope);
                if (scopeId != null) ps.setObject(3, scopeId);
                else ps.setNull(3, java.sql.Types.OTHER);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next();
                }
            } catch (SQLException e) {
                throw new IllegalStateException("is frozen failed", e);
            }
        });
    }

    /** A built-in SQL invariant rule. */
    public final class SqlInvariantRule {
        private final String name;
        private final String severity;
        private final String sql;

        SqlInvariantRule(String name, String severity, String sql) {
            this.name = name;
            this.severity = severity;
            this.sql = sql;
        }

        public String name() { return name; }
        public String severity() { return severity; }

        public CompletableFuture<List<InvariantViolation>> check(TenantContext tenant) {
            return CompletableFuture.supplyAsync(() -> {
                List<InvariantViolation> violations = new ArrayList<>();
                try (Connection c = openConnection();
                     PreparedStatement ps = c.prepareStatement(sql)) {
                    ps.setObject(1, tenant.tenantId());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            String tenantId = rs.getString(1);
                            String subject = rs.getString(2);
                            String detail = rs.getMetaData().getColumnCount() > 2
                                    ? rs.getString(3) : "";
                            violations.add(new InvariantViolation(name, severity, subject, detail));
                        }
                    }
                } catch (SQLException e) {
                    throw new IllegalStateException("invariant rule check failed", e);
                }
                return violations;
            });
        }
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
