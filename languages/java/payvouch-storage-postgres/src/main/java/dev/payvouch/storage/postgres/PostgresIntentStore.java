package dev.payvouch.storage.postgres;

import dev.payvouch.core.intents.PaymentIntent;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/** Persists payment intents (append-only per version) to PostgreSQL. */
public final class PostgresIntentStore {
    private final DataSource dataSource;
    private final String connectionString;

    public PostgresIntentStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public PostgresIntentStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    public CompletableFuture<Void> save(PaymentIntent intent) {
        String canonical = intent.toCanonicalJson();
        byte[] digestBytes;
        try {
            digestBytes = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        String digestHex = HexFormat.of().formatHex(digestBytes);
        Instant expiresAt = intent.expiresAt();
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO payment_intent "
                                 + "(tenant_id, intent_id, version, amount_minor, currency, canonical_json, digest, canon_version, expires_at) "
                                 + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) "
                                 + "ON CONFLICT (tenant_id, intent_id, version) DO NOTHING")) {
                ps.setObject(1, intent.tenantId());
                ps.setObject(2, intent.intentId());
                ps.setInt(3, intent.version());
                ps.setLong(4, intent.amount().minorUnits());
                ps.setString(5, intent.amount().currency().code());
                ps.setString(6, canonical);
                ps.setBytes(7, digestBytes);
                ps.setInt(8, PaymentIntent.CANON_VERSION);
                if (expiresAt != null) ps.setTimestamp(9, Timestamp.from(expiresAt));
                else ps.setNull(9, Types.TIMESTAMP);
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("save intent failed", e);
            }
        });
    }

    public CompletableFuture<StoredIntent> get(UUID tenantId, UUID intentId, int version) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT canonical_json, digest, canon_version FROM payment_intent "
                                 + "WHERE tenant_id=? AND intent_id=? AND version=?")) {
                ps.setObject(1, tenantId);
                ps.setObject(2, intentId);
                ps.setInt(3, version);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    byte[] digestBytes = rs.getBytes(2);
                    return new StoredIntent(tenantId, intentId, version, rs.getString(1),
                            HexFormat.of().formatHex(digestBytes), rs.getInt(3));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("get intent failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
