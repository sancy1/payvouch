package dev.payvouch.storage.postgres;

import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Refunds and disputes (PV-16). Refund is its own operation. Refundable amount is
 * reserved atomically, counting pending and Unknown refunds. Concurrent refunds never
 * exceed captured. Refund timeout is Unknown.
 */
public final class RefundStore {
    private final DataSource dataSource;
    private final String connectionString;

    public RefundStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public RefundStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /**
     * Reserves a refund atomically: captured - (succeeded + pending + unknown) >= amount.
     * Returns the refund id, or null if insufficient refundable amount.
     */
    public CompletableFuture<UUID> reserve(TenantContext tenant, UUID refundOperationId,
                                           UUID originalOperationId, long amountMinor, String currency) {
        UUID refundId = UUID.randomUUID();
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    // Serialize reservations per original operation.
                    try (PreparedStatement lockOp = c.prepareStatement(
                            "SELECT 1 FROM operation WHERE tenant_id=? AND operation_id=? FOR UPDATE")) {
                        lockOp.setObject(1, tenant.tenantId());
                        lockOp.setObject(2, originalOperationId);
                        lockOp.executeQuery().close();
                    }

                    // Captured amount from the original operation's intent. Only a
                    // SUCCEEDED operation has captured funds; anything else (UNKNOWN,
                    // REJECTED, in-flight) must not be refundable.
                    long captured;
                    try (PreparedStatement cap = c.prepareStatement(
                            "SELECT pi.amount_minor, o.execution_state FROM operation o JOIN payment_intent pi "
                                    + "ON pi.tenant_id=o.tenant_id AND pi.intent_id=o.intent_id AND pi.version=o.intent_version "
                                    + "WHERE o.tenant_id=? AND o.operation_id=?")) {
                        cap.setObject(1, tenant.tenantId());
                        cap.setObject(2, originalOperationId);
                        try (ResultSet rs = cap.executeQuery()) {
                            if (!rs.next()) {
                                c.rollback();
                                return null;
                            }
                            if (!"SUCCEEDED".equals(rs.getString(2))) {
                                c.rollback();
                                throw new IllegalStateException(
                                        "Cannot refund: original operation is not SUCCEEDED.");
                            }
                            captured = rs.getLong(1);
                        }
                    }

                    // Already refunded or reserved (pending + unknown count against refundable).
                    long committed;
                    try (PreparedStatement sum = c.prepareStatement(
                            "SELECT COALESCE(SUM(amount_minor),0) FROM refund WHERE tenant_id=? AND original_operation_id=? AND state IN ('PENDING','UNKNOWN','SUCCEEDED')")) {
                        sum.setObject(1, tenant.tenantId());
                        sum.setObject(2, originalOperationId);
                        try (ResultSet rs = sum.executeQuery()) {
                            rs.next();
                            committed = rs.getLong(1);
                        }
                    }

                    if (captured - committed < amountMinor) {
                        c.rollback();
                        return null;
                    }

                    try (PreparedStatement insert = c.prepareStatement(
                            "INSERT INTO refund (tenant_id, refund_id, operation_id, original_operation_id, amount_minor, currency, state) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, 'PENDING')")) {
                        insert.setObject(1, tenant.tenantId());
                        insert.setObject(2, refundId);
                        insert.setObject(3, refundOperationId);
                        insert.setObject(4, originalOperationId);
                        insert.setLong(5, amountMinor);
                        insert.setString(6, currency);
                        insert.executeUpdate();
                    }

                    c.commit();
                    return refundId;
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("refund reserve failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("refund reserve failed", e);
            }
        });
    }

    /** Marks a refund SUCCEEDED or FAILED. Timeout/unclear → UNKNOWN (never FAILED). */
    public CompletableFuture<Void> mark(TenantContext tenant, UUID refundId, String state, String providerRef) {
        if (!state.equals("SUCCEEDED") && !state.equals("FAILED") && !state.equals("UNKNOWN"))
            return CompletableFuture.failedFuture(new IllegalArgumentException("invalid state"));
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE refund SET state=?, provider_ref=?, resolved_at=CASE WHEN ?='PENDING' THEN NULL ELSE now() END "
                                 + "WHERE tenant_id=? AND refund_id=?")) {
                ps.setString(1, state);
                if (providerRef != null) ps.setString(2, providerRef);
                else ps.setNull(2, Types.VARCHAR);
                ps.setString(3, state);
                ps.setObject(4, tenant.tenantId());
                ps.setObject(5, refundId);
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("refund mark failed", e);
            }
        });
    }

    public CompletableFuture<Refund> get(TenantContext tenant, UUID refundId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT refund_id, operation_id, original_operation_id, amount_minor, currency, state, provider_ref "
                                 + "FROM refund WHERE tenant_id=? AND refund_id=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, refundId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    return new Refund(rs.getObject(1, UUID.class), tenant.tenantId(),
                            rs.getObject(2, UUID.class), rs.getObject(3, UUID.class),
                            rs.getLong(4), rs.getString(5), rs.getString(6), rs.getString(7));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("refund get failed", e);
            }
        });
    }

    /** Records a dispute with a deadline. */
    public CompletableFuture<UUID> recordDispute(TenantContext tenant, UUID disputeId, UUID operationId,
                                                 String providerId, long amountMinor, String currency,
                                                 String reason, Instant deadline) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO dispute (tenant_id, dispute_id, operation_id, provider_id, amount_minor, currency, reason, state, deadline) "
                                 + "VALUES (?, ?, ?, ?, ?, ?, ?, 'OPEN', ?)")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, disputeId);
                ps.setObject(3, operationId);
                ps.setString(4, providerId);
                ps.setLong(5, amountMinor);
                ps.setString(6, currency);
                ps.setString(7, reason);
                ps.setTimestamp(8, Timestamp.from(deadline));
                ps.executeUpdate();
                return disputeId;
            } catch (SQLException e) {
                throw new IllegalStateException("record dispute failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
