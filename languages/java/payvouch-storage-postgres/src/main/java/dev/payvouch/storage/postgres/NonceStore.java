package dev.payvouch.storage.postgres;

import dev.payvouch.core.security.ClockHealth;
import dev.payvouch.core.security.MessageSigner;
import dev.payvouch.core.security.SignedMessage;
import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/** Nonce store for replay protection. Nonces are single-use and expire. */
public final class NonceStore {
    private final DataSource dataSource;
    private final String connectionString;

    public NonceStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public NonceStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /** Attempts to record a nonce. Returns false if already used (replay). */
    public CompletableFuture<Boolean> tryRecord(TenantContext tenant, String nonce, Duration ttl) {
        UUID tenantId = tenant.tenantId();
        return CompletableFuture.supplyAsync(() -> {
            try (Connection connection = openConnection();
                 PreparedStatement ps = connection.prepareStatement(
                         "INSERT INTO message_nonce (tenant_id, nonce, expires_at) "
                                 + "VALUES (?, ?, now() + make_interval(secs => ?)) ON CONFLICT DO NOTHING")) {
                ps.setObject(1, tenantId);
                ps.setString(2, nonce);
                ps.setDouble(3, ttl.toMillis() / 1000.0);
                return ps.executeUpdate() == 1;
            } catch (SQLException e) {
                throw new IllegalStateException("nonce record failed", e);
            }
        });
    }

    /** Verifies a signed message: signature valid, nonce fresh, timestamp within skew. */
    public CompletableFuture<Boolean> verify(TenantContext tenant, SignedMessage message,
                                             byte[] key, Duration nonceTtl) {
        return verify(tenant, message, key, nonceTtl, ClockHealth.MAX_SKEW_MS);
    }

    /** Verifies a signed message: signature valid, nonce fresh, timestamp within skew. */
    public CompletableFuture<Boolean> verify(TenantContext tenant, SignedMessage message,
                                             byte[] key, Duration nonceTtl, long maxSkewMs) {
        if (!MessageSigner.verify(message, key)) return CompletableFuture.completedFuture(false); // alteration
        long now = Instant.now().toEpochMilli();
        if (Math.abs(now - message.timestampUnixMs()) > maxSkewMs)
            return CompletableFuture.completedFuture(false); // skew
        return tryRecord(tenant, message.nonce(), nonceTtl); // replay
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
