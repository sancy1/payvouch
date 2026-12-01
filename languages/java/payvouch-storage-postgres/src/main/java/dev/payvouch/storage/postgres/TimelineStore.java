package dev.payvouch.storage.postgres;

import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/** Timeline query: one query shows a payment's timeline (PV-45). */
public final class TimelineStore {
    private final DataSource dataSource;
    private final String connectionString;

    public TimelineStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public TimelineStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    public record TimelineEvent(Instant at, String source, String eventType, String summary) { }

    public CompletableFuture<List<TimelineEvent>> getTimeline(TenantContext tenant, UUID operationId) {
        return CompletableFuture.supplyAsync(() -> {
            List<TimelineEvent> events = new ArrayList<>();
            try (Connection c = openConnection()) {
                // Operation state transitions (operation_event).
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT occurred_at, 'operation_event' AS source, event_type AS event_type, '' AS summary "
                                + "FROM operation_event WHERE tenant_id=? AND operation_id=? ORDER BY seq")) {
                    ps.setObject(1, tenant.tenantId());
                    ps.setObject(2, operationId);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            events.add(new TimelineEvent(rs.getTimestamp(1).toInstant(),
                                    rs.getString(2), rs.getString(3), rs.getString(4)));
                        }
                    }
                }

                // Attempts.
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT created_at, 'attempt' AS source, dispatch_state AS event_type, provider_id AS summary "
                                + "FROM attempt WHERE tenant_id=? AND operation_id=? ORDER BY attempt_no")) {
                    ps.setObject(1, tenant.tenantId());
                    ps.setObject(2, operationId);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            events.add(new TimelineEvent(rs.getTimestamp(1).toInstant(),
                                    rs.getString(2), rs.getString(3), rs.getString(4)));
                        }
                    }
                }

                // Evidence entries.
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT occurred_at, 'evidence' AS source, event_type AS event_type, redacted_payload AS summary "
                                + "FROM evidence_entry WHERE tenant_id=? AND redacted_payload LIKE ? ORDER BY seq")) {
                    ps.setObject(1, tenant.tenantId());
                    ps.setString(2, "%" + operationId + "%");
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            events.add(new TimelineEvent(rs.getTimestamp(1).toInstant(),
                                    rs.getString(2), rs.getString(3), rs.getString(4)));
                        }
                    }
                }
            } catch (SQLException e) {
                throw new IllegalStateException("timeline query failed", e);
            }
            events.sort(Comparator.comparing(TimelineEvent::at));
            return events;
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
