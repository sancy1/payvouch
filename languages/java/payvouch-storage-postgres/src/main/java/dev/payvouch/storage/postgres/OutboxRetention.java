package dev.payvouch.storage.postgres;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/** Retention: removes dispatched outbox rows older than the retention period. */
public final class OutboxRetention {
    private final DataSource dataSource;
    private final String connectionString;

    public OutboxRetention(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public OutboxRetention(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    public CompletableFuture<Integer> purgeDispatched(Duration olderThan) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "DELETE FROM outbox WHERE dispatched_at IS NOT NULL AND dispatched_at < now() - make_interval(secs => ?)")) {
                ps.setDouble(1, olderThan.toMillis() / 1000.0);
                return ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("outbox purge failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
