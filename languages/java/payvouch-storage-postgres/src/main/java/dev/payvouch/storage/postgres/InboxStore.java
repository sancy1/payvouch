package dev.payvouch.storage.postgres;

import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Inbox deduplication: records an incoming message key once; duplicates return false
 * and have no second effect (PV-09).
 */
public final class InboxStore {
    private final DataSource dataSource;
    private final String connectionString;

    public InboxStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public InboxStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /** Returns true if this is the first time the message key is seen. */
    public CompletableFuture<Boolean> tryRecord(TenantContext tenant, String consumer, String messageKey) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO inbox_message (tenant_id, consumer, message_key) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")) {
                ps.setObject(1, tenant.tenantId());
                ps.setString(2, consumer);
                ps.setString(3, messageKey);
                return ps.executeUpdate() == 1;
            } catch (SQLException e) {
                throw new IllegalStateException("inbox record failed", e);
            }
        });
    }

    public CompletableFuture<Void> markProcessed(TenantContext tenant, String consumer, String messageKey) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE inbox_message SET processed_at=now() WHERE tenant_id=? AND consumer=? AND message_key=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setString(2, consumer);
                ps.setString(3, messageKey);
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("inbox mark processed failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
