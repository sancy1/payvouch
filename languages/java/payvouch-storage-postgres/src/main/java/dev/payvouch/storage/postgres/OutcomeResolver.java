package dev.payvouch.storage.postgres;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.payvouch.core.lifecycle.LifecycleDimension;
import dev.payvouch.core.operations.PublicRef;
import dev.payvouch.core.providers.ProfileFact;
import dev.payvouch.core.providers.ProfileFactStatus;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.providers.StatusResult;
import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Turns Unknown into a fact using status queries. Resolution reads; it never writes money.
 * NotExecuted only per profile rules; conflicting evidence opens a case (quarantine).
 */
public final class OutcomeResolver {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OperationStore operations;
    private final DataSource dataSource;
    private final String connectionString;

    public OutcomeResolver(OperationStore operations, DataSource dataSource) {
        this.operations = operations;
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public OutcomeResolver(OperationStore operations, String connectionString) {
        this.operations = operations;
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /** One resolution pass for an UNKNOWN operation. Returns the resulting execution state. */
    public CompletableFuture<String> resolve(TenantContext tenant, UUID operationId,
                                             ProviderAdapter adapter, ProviderProfile profile) {
        return operations.getOperationState(tenant, operationId)
                .thenCompose(state -> {
                    if (state == null)
                        return CompletableFuture.failedFuture(
                                new IllegalStateException("Operation not found."));
                    // UNKNOWN and ACTION_REQUIRED are both resolvable via status query.
                    if (!state.executionState().equals("UNKNOWN")
                            && !state.executionState().equals("ACTION_REQUIRED"))
                        return CompletableFuture.completedFuture(state.executionState()); // nothing to resolve

                    return operations.getLatestAttempt(tenant, operationId)
                            .thenCompose(attempt -> {
                                if (attempt == null)
                                    return CompletableFuture.failedFuture(
                                            new IllegalStateException("No attempt to resolve."));
                                return adapter.queryStatus(attempt.providerRequestRef())
                                        .thenCompose(status -> resolveWithStatus(tenant, operationId, state, status, profile));
                            });
                });
    }

    private CompletableFuture<String> resolveWithStatus(TenantContext tenant, UUID operationId,
                                                        OperationStore.OperationState state,
                                                        StatusResult status, ProviderProfile profile) {
        // Conflicting evidence opens a case: compare against the latest PRIOR evidence.
        return latestEvidenceStatus(tenant, operationId).thenCompose(previousStatus -> {
            boolean conflicting = isTerminal(previousStatus) && isTerminal(status.status())
                    && !previousStatus.equals(status.status());

            // Evidence record for every query.
            return writeEvidence(tenant, operationId, status).thenCompose(v -> {
                if (conflicting) {
                    return operations.quarantine(tenant, operationId, state.rowVersion(),
                                    "conflicting resolution evidence")
                            .thenApply(x -> "QUARANTINED");
                }

                String lifecycleEvent;
                String targetState;
                if ("accepted".equals(status.status())) {
                    lifecycleEvent = "confirmed_success";
                    targetState = "SUCCEEDED";
                } else if ("rejected".equals(status.status())) {
                    lifecycleEvent = "confirmed_rejection";
                    targetState = "REJECTED";
                } else if ("not_found".equals(status.status())
                        && state.executionState().equals("UNKNOWN")
                        && isNotFoundConclusive(profile)) {
                    // conclusive_absence is only legal from UNKNOWN (lifecycle table).
                    lifecycleEvent = "conclusive_absence";
                    targetState = "NOT_EXECUTED";
                } else {
                    lifecycleEvent = null;
                    targetState = null;
                }

                if (lifecycleEvent == null) {
                    // Inconclusive status: an ACTION_REQUIRED operation whose intent has expired moves to
                    // UNKNOWN (expiry is not proof of non-payment; it stays resolvable).
                    if (state.executionState().equals("ACTION_REQUIRED")) {
                        return isIntentExpired(tenant, state).thenCompose(expired -> {
                            if (!expired) return CompletableFuture.completedFuture(state.executionState());
                            return operations.transition(tenant, operationId, state.rowVersion(),
                                            LifecycleDimension.Execution, "ACTION_REQUIRED", "action_expired",
                                            null, null)
                                    .thenApply(x -> "UNKNOWN");
                        });
                    }
                    return CompletableFuture.completedFuture(state.executionState()); // inconclusive
                }

                return operations.transition(tenant, operationId, state.rowVersion(),
                                LifecycleDimension.Execution, state.executionState(), lifecycleEvent,
                                null, null)
                        .thenApply(x -> targetState);
            });
        });
    }

    /** True when the operation's intent has an expires_at in the past. Null expiry never expires. */
    private CompletableFuture<Boolean> isIntentExpired(TenantContext tenant,
                                                       OperationStore.OperationState state) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT expires_at FROM payment_intent WHERE tenant_id=? AND intent_id=? AND version=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, state.intentId());
                ps.setInt(3, state.intentVersion());
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return false;
                    Timestamp ts = rs.getTimestamp(1);
                    if (ts == null) return false;
                    Instant expiresAt = ts.toInstant();
                    return !expiresAt.isAfter(Instant.now());
                }
            } catch (SQLException e) {
                throw new IllegalStateException("intent expiry check failed", e);
            }
        });
    }

    /** NotExecuted only when the profile proves not-found is conclusive (documented AND probed). */
    private static boolean isNotFoundConclusive(ProviderProfile profile) {
        ProfileFact fact = profile.facts() != null ? profile.facts().get("not_found_conclusive") : null;
        return fact != null && fact.status() == ProfileFactStatus.DOCUMENTED_AND_PROBED;
    }

    private CompletableFuture<Void> writeEvidence(TenantContext tenant, UUID operationId, StatusResult status) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    long seq;
                    try (PreparedStatement seqCmd = c.prepareStatement(
                            "SELECT COALESCE(MAX(seq), 0) + 1 FROM operation_event WHERE tenant_id=? AND operation_id=?")) {
                        seqCmd.setObject(1, tenant.tenantId());
                        seqCmd.setObject(2, operationId);
                        try (ResultSet rs = seqCmd.executeQuery()) {
                            seq = rs.next() ? rs.getLong(1) : 1;
                        }
                    }
                    ObjectNode payload = MAPPER.createObjectNode();
                    payload.put("kind", "resolution_query");
                    payload.put("status", status.status());
                    if (status.providerRef() != null) payload.put("providerRef", status.providerRef());
                    insertEvent(c, tenant.tenantId(), operationId, seq, "resolution_query",
                            json(payload));
                    c.commit();
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("write evidence failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("write evidence failed", e);
            }
        });
    }

    private static String json(ObjectNode node) {
        try {
            return MAPPER.writeValueAsString(node);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean isTerminal(String status) {
        return "accepted".equals(status) || "rejected".equals(status);
    }

    private CompletableFuture<String> latestEvidenceStatus(TenantContext tenant, UUID operationId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT redacted_payload->>'status' FROM operation_event "
                                 + "WHERE tenant_id=? AND operation_id=? AND event_type='resolution_query' "
                                 + "ORDER BY seq DESC LIMIT 1")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, operationId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getString(1) : null;
                }
            } catch (SQLException e) {
                throw new IllegalStateException("latest evidence status failed", e);
            }
        });
    }

    /** Unresolved queue for one tenant. */
    public CompletableFuture<List<UnresolvedOperation>> unresolved(UUID tenantId) {
        if (tenantId == null)
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("tenantId is required; use unresolvedAllTenants() for ops sweeps."));
        return unresolvedInternal(tenantId);
    }

    /** Unresolved queue across all tenants. Ops tooling only — never expose to tenant-facing callers. */
    public CompletableFuture<List<UnresolvedOperation>> unresolvedAllTenants() {
        return unresolvedInternal(null);
    }

    private CompletableFuture<List<UnresolvedOperation>> unresolvedInternal(UUID tenantId) {
        return CompletableFuture.supplyAsync(() -> {
            String sql = "SELECT o.operation_id, o.public_ref, o.tenant_id, i.amount_minor, i.currency, o.created_at "
                    + "FROM operation o "
                    + "JOIN payment_intent i ON i.tenant_id=o.tenant_id AND i.intent_id=o.intent_id AND i.version=o.intent_version "
                    + "WHERE o.execution_state IN ('UNKNOWN','ACTION_REQUIRED')";
            boolean filterTenant = tenantId != null;
            if (filterTenant) sql += " AND o.tenant_id=?";
            List<UnresolvedOperation> results = new ArrayList<>();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(sql)) {
                if (filterTenant) ps.setObject(1, tenantId);
                try (ResultSet rs = ps.executeQuery()) {
                    Instant now = Instant.now();
                    while (rs.next()) {
                        Instant createdAt = rs.getTimestamp(6).toInstant();
                        results.add(new UnresolvedOperation(rs.getObject(1, UUID.class),
                                PublicRef.parse(rs.getString(2)), rs.getObject(3, UUID.class),
                                rs.getLong(4), rs.getString(5),
                                Duration.between(createdAt, now), createdAt));
                    }
                }
            } catch (SQLException e) {
                throw new IllegalStateException("unresolved query failed", e);
            }
            return results;
        });
    }

    /**
     * Audited manual resolution. Requires operator identity and reason. Resolution reads;
     * it never writes money — it only records a fact about what already happened.
     */
    public CompletableFuture<String> resolveManually(TenantContext tenant, UUID operationId,
                                                     String operatorId, String reason, String targetState) {
        if (operatorId == null || operatorId.isBlank())
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("Operator identity is required."));
        if (reason == null || reason.isBlank())
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("Reason is required."));
        String lifecycleEvent = switch (targetState) {
            case "SUCCEEDED" -> "confirmed_success";
            case "REJECTED" -> "confirmed_rejection";
            case "NOT_EXECUTED" -> "conclusive_absence";
            default -> throw new IllegalArgumentException(
                    "Invalid manual resolution target '" + targetState + "'.");
        };

        return operations.getOperationState(tenant, operationId)
                .thenCompose(state -> {
                    if (state == null)
                        return CompletableFuture.failedFuture(
                                new IllegalStateException("Operation not found."));
                    if (!state.executionState().equals("UNKNOWN"))
                        return CompletableFuture.failedFuture(new IllegalStateException(
                                "Operation is " + state.executionState()
                                        + ", not UNKNOWN; manual resolution requires UNKNOWN."));
                    try {
                        ObjectNode payload = MAPPER.createObjectNode();
                        payload.put("kind", "manual_resolution");
                        payload.put("operatorId", operatorId);
                        payload.put("reason", reason);
                        payload.put("from", "UNKNOWN");
                        payload.put("to", targetState);
                        String auditPayload = MAPPER.writeValueAsString(payload);
                        return operations.transition(tenant, operationId, state.rowVersion(),
                                LifecycleDimension.Execution, "UNKNOWN", lifecycleEvent,
                                "manual_resolution", auditPayload);
                    } catch (Exception e) {
                        return CompletableFuture.failedFuture(e);
                    }
                });
    }

    private static void insertEvent(Connection c, UUID tenantId, UUID operationId, long seq,
                                    String eventType, String payloadJson) throws SQLException {
        try (PreparedStatement evt = c.prepareStatement(
                "INSERT INTO operation_event (tenant_id, operation_id, seq, event_type, schema_version, occurred_at, redacted_payload) "
                        + "VALUES (?, ?, ?, ?, 1, now(), ?::jsonb)")) {
            evt.setObject(1, tenantId);
            evt.setObject(2, operationId);
            evt.setLong(3, seq);
            evt.setString(4, eventType);
            evt.setString(5, payloadJson);
            evt.executeUpdate();
        }
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
