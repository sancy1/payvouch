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
 * Polling dispatcher: delivers committed outbox events to the application handler and marks
 * them dispatched only after the handler succeeds. No broker dependency. Crash between commit
 * and handler still delivers once the process returns.
 */
public final class OutboxDispatcher {
    private final DataSource dataSource;
    private final String connectionString;

    public OutboxDispatcher(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public OutboxDispatcher(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /** Delivers all pending outbox events. Returns the number delivered. */
    public CompletableFuture<Integer> dispatchPending(OutboxHandler handler, int limit, UUID tenantId) {
        return findPending(limit, tenantId).thenCompose(pending -> {
            CompletableFuture<Integer> chain = CompletableFuture.completedFuture(0);
            for (OutboxEvent evt : pending) {
                // throws -> stays pending
                chain = chain.thenCompose(count -> handler.handle(evt)
                        .thenCompose(v -> markDispatched(evt))
                        .thenApply(x -> count + 1));
            }
            return chain;
        });
    }

    public CompletableFuture<Integer> dispatchPending(OutboxHandler handler) {
        return dispatchPending(handler, 100, null);
    }

    private CompletableFuture<List<OutboxEvent>> findPending(int limit, UUID tenantId) {
        return CompletableFuture.supplyAsync(() -> {
            String sql = "SELECT o.tenant_id, o.operation_id, o.seq, e.event_type, e.redacted_payload::text "
                    + "FROM outbox o JOIN operation_event e ON e.tenant_id=o.tenant_id AND e.operation_id=o.operation_id AND e.seq=o.seq "
                    + "WHERE o.dispatched_at IS NULL";
            boolean filterTenant = tenantId != null;
            if (filterTenant) sql += " AND o.tenant_id=?";
            sql += " ORDER BY o.seq LIMIT ?";
            List<OutboxEvent> pending = new ArrayList<>();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(sql)) {
                int idx = 1;
                if (filterTenant) ps.setObject(idx++, tenantId);
                ps.setInt(idx, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        pending.add(new OutboxEvent(rs.getObject(1, UUID.class),
                                rs.getObject(2, UUID.class), rs.getLong(3),
                                rs.getString(4), rs.getString(5)));
                    }
                }
            } catch (SQLException e) {
                throw new IllegalStateException("outbox pending query failed", e);
            }
            return pending;
        });
    }

    private CompletableFuture<Void> markDispatched(OutboxEvent evt) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE outbox SET dispatched_at=now() WHERE tenant_id=? AND operation_id=? AND seq=?")) {
                ps.setObject(1, evt.tenantId());
                ps.setObject(2, evt.operationId());
                ps.setLong(3, evt.seq());
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("mark dispatched failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
