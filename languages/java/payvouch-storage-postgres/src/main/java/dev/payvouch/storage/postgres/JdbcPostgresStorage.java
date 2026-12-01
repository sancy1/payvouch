package dev.payvouch.storage.postgres;

import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/** JDBC implementation of {@link PostgresStorage}. Every operation requires a tenant context (INV-14). */
public final class JdbcPostgresStorage implements PostgresStorage {
    private final DataSource dataSource;
    private final String connectionString;

    public JdbcPostgresStorage(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public JdbcPostgresStorage(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    @Override
    public <T> CompletableFuture<T> execute(TenantContext tenant, SqlWork<T> work) {
        UUID tenantId = tenant.tenantId();
        if (tenantId == null || tenantId.equals(new UUID(0, 0)))
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("Tenant context is required."));

        return CompletableFuture.supplyAsync(() -> {
            try (Connection connection = openConnection()) {
                boolean previousAutoCommit = connection.getAutoCommit();
                connection.setAutoCommit(false);
                try {
                    T result = work.apply(connection);
                    connection.commit();
                    return result;
                } catch (SQLException | RuntimeException e) {
                    try { connection.rollback(); } catch (SQLException ignored) { }
                    throw e instanceof RuntimeException re ? re
                            : new IllegalStateException("storage work failed", e);
                } finally {
                    connection.setAutoCommit(previousAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("storage connection failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
