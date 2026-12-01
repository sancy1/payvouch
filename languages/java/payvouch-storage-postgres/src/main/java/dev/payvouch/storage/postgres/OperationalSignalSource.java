package dev.payvouch.storage.postgres;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

public final class OperationalSignalSource {
    private final DataSource dataSource;
    private final String connectionString;

    public OperationalSignalSource(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public OperationalSignalSource(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    public CompletableFuture<OperationalSignals> get() {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                Duration oldestUnknown = null;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT EXTRACT(EPOCH FROM (now() - MIN(created_at))) FROM operation WHERE execution_state='UNKNOWN'")) {
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next() && rs.getObject(1) != null) {
                            oldestUnknown = Duration.ofMillis((long) (rs.getDouble(1) * 1000));
                        }
                    }
                }

                long duplicates = 0;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT COALESCE(SUM(duplicate_count), 0) FROM webhook_inbox")) {
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) duplicates = rs.getLong(1);
                    }
                }

                Duration webhookLag = null;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT EXTRACT(EPOCH FROM (now() - MIN(received_at))) FROM webhook_inbox WHERE status IN ('RECEIVED','CONFIRMING')")) {
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next() && rs.getObject(1) != null) {
                            webhookLag = Duration.ofMillis((long) (rs.getDouble(1) * 1000));
                        }
                    }
                }

                return new OperationalSignals(oldestUnknown, duplicates, webhookLag);
            } catch (SQLException e) {
                throw new IllegalStateException("operational signals failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
