package dev.payvouch.storage.postgres;

import dev.payvouch.core.crypto.CryptoProvider;
import dev.payvouch.core.crypto.ProtectedObject;
import dev.payvouch.core.storage.TenantContext;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Tokenisation and method references (PV-34). Applications hold opaque references;
 * provider tokens stay encrypted behind them. Token use is tenant-checked.
 * No card data reaches the server.
 */
public final class MethodReferenceStore {
    private static final SecureRandom RANDOM = new SecureRandom();

    private final DataSource dataSource;
    private final String connectionString;
    private final CryptoProvider crypto;

    public MethodReferenceStore(DataSource dataSource, CryptoProvider crypto) {
        this.dataSource = dataSource;
        this.connectionString = null;
        this.crypto = crypto;
    }

    public MethodReferenceStore(String connectionString, CryptoProvider crypto) {
        this.dataSource = null;
        this.connectionString = connectionString;
        this.crypto = crypto;
    }

    /** Creates an opaque reference for a provider token. Returns the reference ID. */
    public CompletableFuture<String> create(TenantContext tenant, String provider, String providerToken) {
        byte[] random = new byte[24];
        RANDOM.nextBytes(random);
        String referenceId = "pmr_" + Base64.getUrlEncoder().withoutPadding().encodeToString(random);
        return crypto.encrypt(providerToken.getBytes(StandardCharsets.UTF_8))
                .thenCompose(encrypted -> CompletableFuture.supplyAsync(() -> {
                    try (Connection c = openConnection();
                         PreparedStatement ps = c.prepareStatement(
                                 "INSERT INTO method_reference (tenant_id, reference_id, provider, encrypted_token, key_id, key_version, state) "
                                         + "VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE')")) {
                        ps.setObject(1, tenant.tenantId());
                        ps.setString(2, referenceId);
                        ps.setString(3, provider);
                        ps.setBytes(4, encrypted.data());
                        ps.setString(5, encrypted.id());
                        ps.setInt(6, encrypted.keyVersion());
                        ps.executeUpdate();
                        return referenceId;
                    } catch (SQLException e) {
                        throw new IllegalStateException("method reference create failed", e);
                    }
                }));
    }

    /** Resolved reference: provider + token. */
    public record ResolvedReference(String provider, String token) { }

    /** Resolves a reference to its provider token. Tenant-checked; returns null if not found/revoked/deleted. */
    public CompletableFuture<ResolvedReference> resolve(TenantContext tenant, String referenceId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT provider, encrypted_token, key_id, key_version, state FROM method_reference WHERE tenant_id=? AND reference_id=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setString(2, referenceId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    String provider = rs.getString(1);
                    byte[] encrypted = rs.getBytes(2);
                    String keyId = rs.getString(3);
                    int keyVersion = rs.getInt(4);
                    String state = rs.getString(5);
                    if (!"ACTIVE".equals(state)) return null;
                    return new Object[]{provider, new ProtectedObject(encrypted, keyId, keyVersion)};
                }
            } catch (SQLException e) {
                throw new IllegalStateException("method reference resolve failed", e);
            }
        }).thenCompose(row -> {
            if (row == null) return CompletableFuture.completedFuture(null);
            String provider = (String) row[0];
            ProtectedObject obj = (ProtectedObject) row[1];
            return crypto.decrypt(obj).thenApply(decrypted -> {
                if (decrypted == null) return null;
                return new ResolvedReference(provider, new String(decrypted, StandardCharsets.UTF_8));
            });
        });
    }

    /** Revokes a reference. Token use is tenant-checked. */
    public CompletableFuture<Boolean> revoke(TenantContext tenant, String referenceId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE method_reference SET state='REVOKED', revoked_at=now() WHERE tenant_id=? AND reference_id=? AND state='ACTIVE'")) {
                ps.setObject(1, tenant.tenantId());
                ps.setString(2, referenceId);
                return ps.executeUpdate() == 1;
            } catch (SQLException e) {
                throw new IllegalStateException("method reference revoke failed", e);
            }
        });
    }

    /** Deletes a reference (crypto-shredding: token is unrecoverable). */
    public CompletableFuture<Boolean> delete(TenantContext tenant, String referenceId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE method_reference SET state='DELETED', encrypted_token='\\x'::bytea WHERE tenant_id=? AND reference_id=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setString(2, referenceId);
                return ps.executeUpdate() == 1;
            } catch (SQLException e) {
                throw new IllegalStateException("method reference delete failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
