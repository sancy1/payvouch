package dev.payvouch.storage.postgres;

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
 * Relay dispatcher: publishes committed outbox events to a broker via {@link OutboxRelay}.
 * Per-operation ordering: events are published in (operation_id, seq) order and a failed
 * publish stops the batch (no skipping ahead). Broker outage loses nothing: unpublished
 * events stay pending and are retried; relay restart re-reads from the outbox.
 * Events that exceed maxAttempts are moved to the dead-letter table.
 */
public final class OutboxRelayDispatcher {
    private final DataSource dataSource;
    private final String connectionString;

    public OutboxRelayDispatcher(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public OutboxRelayDispatcher(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    private record Pending(OutboxMessage message, int attempts) { }

    /** Dispatches pending events, stopping the batch on first publish failure. */
    public CompletableFuture<Integer> dispatchBatch(OutboxRelay relay, int limit, int maxAttempts,
                                                    UUID tenantId) {
        return findPending(limit, tenantId).thenCompose(pending -> {
            int published = 0;
            for (Pending p : pending) {
                try {
                    relay.publish(p.message()).join();
                    markDispatched(p.message()).join();
                    published++;
                } catch (Exception ex) {
                    Throwable cause = ex instanceof java.util.concurrent.CompletionException ce
                            && ce.getCause() != null ? ce.getCause() : ex;
                    recordFailure(p.message(), p.attempts() + 1,
                            cause.getMessage() != null ? cause.getMessage() : cause.getClass().getSimpleName(),
                            maxAttempts).join();
                    break; // stop the batch: preserve per-operation ordering, retry later
                }
            }
            return CompletableFuture.completedFuture(published);
        });
    }

    private CompletableFuture<List<Pending>> findPending(int limit, UUID tenantId) {
        return CompletableFuture.supplyAsync(() -> {
            String sql = "SELECT o.tenant_id, o.operation_id, o.seq, e.event_type, e.redacted_payload::text, o.publish_attempts "
                    + "FROM outbox o JOIN operation_event e ON e.tenant_id=o.tenant_id AND e.operation_id=o.operation_id AND e.seq=o.seq "
                    + "WHERE o.dispatched_at IS NULL";
            boolean filterTenant = tenantId != null;
            if (filterTenant) sql += " AND o.tenant_id=?";
            sql += " ORDER BY o.operation_id, o.seq LIMIT ?";
            List<Pending> pending = new ArrayList<>();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(sql)) {
                int idx = 1;
                if (filterTenant) ps.setObject(idx++, tenantId);
                ps.setInt(idx, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        UUID tid = rs.getObject(1, UUID.class);
                        UUID operationId = rs.getObject(2, UUID.class);
                        long seq = rs.getLong(3);
                        pending.add(new Pending(new OutboxMessage(tid, operationId, seq,
                                rs.getString(4), rs.getString(5), operationId.toString()),
                                rs.getInt(6)));
                    }
                }
            } catch (SQLException e) {
                throw new IllegalStateException("outbox pending query failed", e);
            }
            return pending;
        });
    }

    private CompletableFuture<Void> markDispatched(OutboxMessage message) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE outbox SET dispatched_at=now() WHERE tenant_id=? AND operation_id=? AND seq=?")) {
                ps.setObject(1, message.tenantId());
                ps.setObject(2, message.operationId());
                ps.setLong(3, message.seq());
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("mark dispatched failed", e);
            }
        });
    }

    private CompletableFuture<Void> recordFailure(OutboxMessage message, int attempts, String error,
                                                  int maxAttempts) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    if (attempts >= maxAttempts) {
                        try (PreparedStatement dead = c.prepareStatement(
                                "INSERT INTO outbox_dead_letter (tenant_id, operation_id, seq, event_type, payload, attempts, last_error) "
                                        + "SELECT o.tenant_id, o.operation_id, o.seq, e.event_type, e.redacted_payload::text, ?, ? "
                                        + "FROM outbox o JOIN operation_event e ON e.tenant_id=o.tenant_id AND e.operation_id=o.operation_id AND e.seq=o.seq "
                                        + "WHERE o.tenant_id=? AND o.operation_id=? AND o.seq=? ON CONFLICT DO NOTHING")) {
                            dead.setInt(1, attempts);
                            dead.setString(2, error);
                            dead.setObject(3, message.tenantId());
                            dead.setObject(4, message.operationId());
                            dead.setLong(5, message.seq());
                            dead.executeUpdate();
                        }
                        try (PreparedStatement remove = c.prepareStatement(
                                "DELETE FROM outbox WHERE tenant_id=? AND operation_id=? AND seq=?")) {
                            remove.setObject(1, message.tenantId());
                            remove.setObject(2, message.operationId());
                            remove.setLong(3, message.seq());
                            remove.executeUpdate();
                        }
                    } else {
                        try (PreparedStatement update = c.prepareStatement(
                                "UPDATE outbox SET publish_attempts=?, last_error=? WHERE tenant_id=? AND operation_id=? AND seq=?")) {
                            update.setInt(1, attempts);
                            update.setString(2, error);
                            update.setObject(3, message.tenantId());
                            update.setObject(4, message.operationId());
                            update.setLong(5, message.seq());
                            update.executeUpdate();
                        }
                    }
                    c.commit();
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("record failure failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("record failure failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
