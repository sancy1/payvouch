package dev.payvouch.storage.postgres;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.payvouch.core.lifecycle.LifecycleDimension;
import dev.payvouch.core.lifecycle.LifecycleTables;
import dev.payvouch.core.operations.Attempt;
import dev.payvouch.core.operations.ExecutionStateCodec;
import dev.payvouch.core.operations.Operation;
import dev.payvouch.core.operations.PublicRef;
import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/** Stores operations and attempts; resolves any stored reference to one operation within a tenant. */
public final class OperationStore {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final DataSource dataSource;
    private final String connectionString;

    public OperationStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public OperationStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /** Current execution state and optimistic version of an operation. */
    public record OperationState(UUID operationId, String executionState, long rowVersion,
                                 UUID intentId, int intentVersion) { }

    public CompletableFuture<Void> saveOperation(Operation operation) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO operation (tenant_id, operation_id, public_ref, intent_id, intent_version, execution_state) "
                                 + "VALUES (?, ?, ?, ?, ?, ?)")) {
                ps.setObject(1, operation.tenantId());
                ps.setObject(2, operation.operationId());
                ps.setString(3, operation.publicRef().value());
                ps.setObject(4, operation.intentId());
                ps.setInt(5, operation.intentVersion());
                ps.setString(6, ExecutionStateCodec.toStorageString(operation.state()));
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("save operation failed", e);
            }
        });
    }

    public CompletableFuture<Void> saveAttempt(Attempt attempt) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO attempt (tenant_id, operation_id, attempt_no, provider_id, provider_request_ref, provider_ref, dispatch_state, fencing_token, lease_expires_at) "
                                 + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, CASE WHEN ? IS NULL THEN NULL ELSE now() + make_interval(secs => ?) END)")) {
                ps.setObject(1, attempt.tenantId());
                ps.setObject(2, attempt.operationId());
                ps.setInt(3, attempt.attemptNo());
                ps.setString(4, attempt.providerId());
                ps.setString(5, attempt.providerRequestRef());
                if (attempt.providerRef() != null) ps.setString(6, attempt.providerRef());
                else ps.setNull(6, java.sql.Types.VARCHAR);
                ps.setString(7, attempt.dispatchState());
                ps.setLong(8, attempt.fencingToken());
                if (attempt.leaseSeconds() != null) {
                    ps.setInt(9, attempt.leaseSeconds());
                    ps.setInt(10, attempt.leaseSeconds());
                } else {
                    ps.setNull(9, java.sql.Types.INTEGER);
                    ps.setNull(10, java.sql.Types.INTEGER);
                }
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("save attempt failed", e);
            }
        });
    }

    public CompletableFuture<Operation> resolveByPublicRef(TenantContext tenant, String publicRef) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT operation_id, public_ref, intent_id, intent_version, execution_state "
                                 + "FROM operation WHERE tenant_id=? AND public_ref=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setString(2, publicRef);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    return new Operation(rs.getObject(1, UUID.class),
                            PublicRef.parse(rs.getString(2)), tenant.tenantId(),
                            rs.getObject(3, UUID.class), rs.getInt(4),
                            ExecutionStateCodec.fromStorageString(rs.getString(5)));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("resolve by public ref failed", e);
            }
        });
    }

    public CompletableFuture<Operation> resolveByProviderRequestRef(TenantContext tenant,
                                                                    String providerId, String providerRequestRef) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT o.operation_id, o.public_ref, o.intent_id, o.intent_version, o.execution_state "
                                 + "FROM operation o JOIN attempt a ON a.tenant_id = o.tenant_id AND a.operation_id = o.operation_id "
                                 + "WHERE a.tenant_id=? AND a.provider_id=? AND a.provider_request_ref=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setString(2, providerId);
                ps.setString(3, providerRequestRef);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    return new Operation(rs.getObject(1, UUID.class),
                            PublicRef.parse(rs.getString(2)), tenant.tenantId(),
                            rs.getObject(3, UUID.class), rs.getInt(4),
                            ExecutionStateCodec.fromStorageString(rs.getString(5)));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("resolve by provider request ref failed", e);
            }
        });
    }

    public CompletableFuture<OperationState> getOperationState(TenantContext tenant, UUID operationId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT execution_state, row_version, intent_id, intent_version "
                                 + "FROM operation WHERE tenant_id=? AND operation_id=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, operationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    return new OperationState(operationId, rs.getString(1), rs.getLong(2),
                            rs.getObject(3, UUID.class), rs.getInt(4));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("get operation state failed", e);
            }
        });
    }

    /** Reads the latest attempt for an operation. */
    public CompletableFuture<Attempt> getLatestAttempt(TenantContext tenant, UUID operationId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT attempt_no, provider_id, provider_request_ref, provider_ref, dispatch_state, fencing_token "
                                 + "FROM attempt WHERE tenant_id=? AND operation_id=? ORDER BY attempt_no DESC LIMIT 1")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, operationId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    return new Attempt(operationId, tenant.tenantId(), rs.getInt(1), rs.getString(2),
                            rs.getString(3), rs.getString(4), rs.getString(5), rs.getLong(6));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("get latest attempt failed", e);
            }
        });
    }

    /** Updates an attempt's dispatch state and provider reference after the call. */
    public CompletableFuture<Void> updateAttempt(TenantContext tenant, UUID operationId, int attemptNo,
                                                 String dispatchState, String providerRef) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE attempt SET dispatch_state=?, provider_ref=? "
                                 + "WHERE tenant_id=? AND operation_id=? AND attempt_no=?")) {
                ps.setString(1, dispatchState);
                if (providerRef != null) ps.setString(2, providerRef);
                else ps.setNull(2, java.sql.Types.VARCHAR);
                ps.setObject(3, tenant.tenantId());
                ps.setObject(4, operationId);
                ps.setInt(5, attemptNo);
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("update attempt failed", e);
            }
        });
    }

    private static String stateColumn(LifecycleDimension dimension) {
        return switch (dimension) {
            case Execution -> "execution_state";
            case Amount -> "amount_state";
            case Settlement -> "settlement_state";
            case Dispute -> "dispute_state";
        };
    }

    /**
     * Applies a legal lifecycle transition with optimistic versioning and writes the event.
     * Throws {@link ConcurrencyException} on lost update, {@link IllegalStateException} on illegal transition.
     */
    public CompletableFuture<String> transition(TenantContext tenant, UUID operationId, long expectedRowVersion,
                                                LifecycleDimension dimension, String fromState, String eventName,
                                                String auditEventType, String auditPayloadJson) {
        return CompletableFuture.supplyAsync(() -> {
            String toState = LifecycleTables.requireTransition(dimension, fromState, eventName);
            String column = stateColumn(dimension);

            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    // Lock the operation row and verify state + version.
                    try (PreparedStatement check = c.prepareStatement(
                            "SELECT row_version, " + column + " FROM operation WHERE tenant_id=? AND operation_id=? FOR UPDATE")) {
                        check.setObject(1, tenant.tenantId());
                        check.setObject(2, operationId);
                        try (ResultSet rs = check.executeQuery()) {
                            if (!rs.next()) throw new ConcurrencyException("Operation not found.");
                            long rowVersion = rs.getLong(1);
                            String currentState = rs.getString(2);
                            if (rowVersion != expectedRowVersion)
                                throw new ConcurrencyException("Row version mismatch: expected "
                                        + expectedRowVersion + ", found " + rowVersion + ".");
                            if (!currentState.equals(fromState))
                                throw new IllegalStateException("State mismatch: expected " + fromState
                                        + ", found " + currentState + ".");
                        }
                    }

                    // Next event sequence.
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
                    payload.put("dimension", dimension.name());
                    payload.put("from", fromState);
                    payload.put("to", toState);
                    insertEvent(c, tenant.tenantId(), operationId, seq, eventName,
                            json(payload));

                    try (PreparedStatement upd = c.prepareStatement(
                            "UPDATE operation SET " + column + "=?, row_version=row_version+1 "
                                    + "WHERE tenant_id=? AND operation_id=?")) {
                        upd.setString(1, toState);
                        upd.setObject(2, tenant.tenantId());
                        upd.setObject(3, operationId);
                        upd.executeUpdate();
                    }

                    if (auditEventType != null) {
                        insertEvent(c, tenant.tenantId(), operationId, seq + 1, auditEventType,
                                auditPayloadJson != null ? auditPayloadJson : "{}");
                    }

                    // Outbox row in the same transaction as the state change (PV-09).
                    try (PreparedStatement outbox = c.prepareStatement(
                            "INSERT INTO outbox (tenant_id, operation_id, seq) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")) {
                        outbox.setObject(1, tenant.tenantId());
                        outbox.setObject(2, operationId);
                        outbox.setLong(3, seq);
                        outbox.executeUpdate();
                    }

                    c.commit();
                    return toState;
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("transition failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("transition failed", e);
            }
        });
    }

    /** Quarantines an operation (e.g. unmapped provider status). Bypasses the transition table by design. */
    public CompletableFuture<Void> quarantine(TenantContext tenant, UUID operationId,
                                              long expectedRowVersion, String reason) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    try (PreparedStatement check = c.prepareStatement(
                            "SELECT row_version, execution_state FROM operation WHERE tenant_id=? AND operation_id=? FOR UPDATE")) {
                        check.setObject(1, tenant.tenantId());
                        check.setObject(2, operationId);
                        try (ResultSet rs = check.executeQuery()) {
                            if (!rs.next()) throw new ConcurrencyException("Operation not found.");
                            if (rs.getLong(1) != expectedRowVersion)
                                throw new ConcurrencyException("Row version mismatch: expected "
                                        + expectedRowVersion + ", found " + rs.getLong(1) + ".");
                        }
                    }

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
                    payload.put("reason", reason);
                    insertEvent(c, tenant.tenantId(), operationId, seq, "quarantine",
                            json(payload));

                    try (PreparedStatement upd = c.prepareStatement(
                            "UPDATE operation SET execution_state='QUARANTINED', row_version=row_version+1 "
                                    + "WHERE tenant_id=? AND operation_id=?")) {
                        upd.setObject(1, tenant.tenantId());
                        upd.setObject(2, operationId);
                        upd.executeUpdate();
                    }

                    c.commit();
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("quarantine failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("quarantine failed", e);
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
