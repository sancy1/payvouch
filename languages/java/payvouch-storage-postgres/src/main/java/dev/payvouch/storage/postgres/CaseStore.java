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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Durable case store (PV-44). Cases and their timelines are append-only;
 * closing a case writes a CLOSE event rather than mutating history.
 */
public final class CaseStore {
    private final DataSource dataSource;
    private final String connectionString;

    public CaseStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public CaseStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /** Opens a case and records the OPEN event atomically. */
    public CompletableFuture<UUID> open(TenantContext tenant, UUID operationId, String caseType,
                                        java.time.Duration deadline, Instant now) {
        UUID caseId = UUID.randomUUID();
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    try (PreparedStatement ps = c.prepareStatement(
                            "INSERT INTO payment_case (tenant_id, case_id, operation_id, case_type, status, deadline, opened_at) "
                                    + "VALUES (?, ?, ?, ?, 'OPEN', ?, ?)")) {
                        ps.setObject(1, tenant.tenantId());
                        ps.setObject(2, caseId);
                        if (operationId != null) ps.setObject(3, operationId);
                        else ps.setNull(3, Types.OTHER);
                        ps.setString(4, caseType);
                        ps.setTimestamp(5, Timestamp.from(now.plus(deadline)));
                        ps.setTimestamp(6, Timestamp.from(now));
                        ps.executeUpdate();
                    }
                    insertEvent(c, tenant.tenantId(), caseId, "OPEN", "", now);
                    c.commit();
                    return caseId;
                } catch (SQLException e) {
                    c.rollback();
                    throw e;
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("open case failed", e);
            }
        });
    }

    /** Appends an event to a case timeline. */
    public CompletableFuture<Void> appendEvent(TenantContext tenant, UUID caseId,
                                               String eventType, String detail) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    insertEvent(c, tenant.tenantId(), caseId, eventType, detail, Instant.now());
                    c.commit();
                } catch (SQLException e) {
                    c.rollback();
                    throw e;
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("append case event failed", e);
            }
        });
    }

    /** Closes a case: writes CLOSE event and marks status (status column is the only mutable field). */
    public CompletableFuture<Boolean> close(TenantContext tenant, UUID caseId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    int updated;
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE payment_case SET status='CLOSED', closed_at=now() "
                                    + "WHERE tenant_id=? AND case_id=? AND status='OPEN'")) {
                        ps.setObject(1, tenant.tenantId());
                        ps.setObject(2, caseId);
                        updated = ps.executeUpdate();
                    }
                    if (updated == 0) {
                        c.rollback();
                        return false;
                    }
                    insertEvent(c, tenant.tenantId(), caseId, "CLOSE", "", Instant.now());
                    c.commit();
                    return true;
                } catch (SQLException e) {
                    c.rollback();
                    throw e;
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("close case failed", e);
            }
        });
    }

    public CompletableFuture<StoredCase> get(TenantContext tenant, UUID caseId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT case_id, operation_id, case_type, status, deadline, opened_at "
                                 + "FROM payment_case WHERE tenant_id=? AND case_id=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, caseId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    UUID opId = rs.getObject(2, UUID.class);
                    Timestamp deadline = rs.getTimestamp(5);
                    return new StoredCase(rs.getObject(1, UUID.class), tenant.tenantId(), opId,
                            rs.getString(3), rs.getString(4),
                            deadline != null ? deadline.toInstant() : null,
                            rs.getTimestamp(6).toInstant());
                }
            } catch (SQLException e) {
                throw new IllegalStateException("get case failed", e);
            }
        });
    }

    public CompletableFuture<List<CaseEvent>> getEvents(TenantContext tenant, UUID caseId) {
        return CompletableFuture.supplyAsync(() -> {
            List<CaseEvent> events = new ArrayList<>();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT seq, event_type, detail, occurred_at FROM payment_case_event "
                                 + "WHERE tenant_id=? AND case_id=? ORDER BY seq")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, caseId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        events.add(new CaseEvent(rs.getLong(1), rs.getString(2), rs.getString(3),
                                rs.getTimestamp(4).toInstant()));
                    }
                }
            } catch (SQLException e) {
                throw new IllegalStateException("get case events failed", e);
            }
            return events;
        });
    }

    private static void insertEvent(Connection c, UUID tenantId, UUID caseId,
                                    String eventType, String detail, Instant at) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO payment_case_event (tenant_id, case_id, seq, event_type, detail, occurred_at) "
                        + "SELECT ?, ?, COALESCE(MAX(seq),0)+1, ?, ?, ? FROM payment_case_event "
                        + "WHERE tenant_id=? AND case_id=?")) {
            ps.setObject(1, tenantId);
            ps.setObject(2, caseId);
            ps.setString(3, eventType);
            ps.setString(4, detail);
            ps.setTimestamp(5, Timestamp.from(at));
            ps.setObject(6, tenantId);
            ps.setObject(7, caseId);
            ps.executeUpdate();
        }
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
