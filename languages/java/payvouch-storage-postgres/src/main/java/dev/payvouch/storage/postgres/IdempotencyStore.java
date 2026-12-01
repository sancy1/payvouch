package dev.payvouch.storage.postgres;

import dev.payvouch.core.idempotency.IdempotencyKey;
import dev.payvouch.core.operations.PublicRef;
import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Durable idempotency: atomic reservation of (tenant, key, fingerprint, operationId).
 * The idempotency_key row is the uniqueness record (never expires); response caching is separate.
 */
public final class IdempotencyStore {
    private final DataSource dataSource;
    private final String connectionString;

    public IdempotencyStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public IdempotencyStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /**
     * Reserves an idempotency key and creates the operation atomically.
     * Same key + same fingerprint → Replay with the existing operation.
     * Same key + different fingerprint → Mismatch (caller maps to 422).
     */
    public CompletableFuture<ReservationResult> reserve(TenantContext tenant, String idemKey,
                                                        String fingerprint, UUID intentId, int intentVersion) {
        IdempotencyKey.validate(idemKey);
        byte[] fingerprintBytes = HexFormat.of().parseHex(fingerprint);
        UUID operationId = uuidV7();
        PublicRef publicRef = PublicRef.newRef();

        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    // Atomic reservation: 0 rows means the key already exists.
                    int inserted;
                    try (PreparedStatement reserve = c.prepareStatement(
                            "INSERT INTO idempotency_key (tenant_id, idem_key, fingerprint, operation_id) "
                                    + "VALUES (?, ?, ?, ?) ON CONFLICT (tenant_id, idem_key) DO NOTHING")) {
                        reserve.setObject(1, tenant.tenantId());
                        reserve.setString(2, idemKey);
                        reserve.setBytes(3, fingerprintBytes);
                        reserve.setObject(4, operationId);
                        inserted = reserve.executeUpdate();
                    }

                    if (inserted == 0) {
                        c.rollback();
                        UUID existingOperationId;
                        boolean fingerprintMatches;
                        try (PreparedStatement lookup = c.prepareStatement(
                                "SELECT fingerprint, operation_id FROM idempotency_key WHERE tenant_id=? AND idem_key=?")) {
                            lookup.setObject(1, tenant.tenantId());
                            lookup.setString(2, idemKey);
                            try (ResultSet rs = lookup.executeQuery()) {
                                if (!rs.next())
                                    throw new IllegalStateException(
                                            "Idempotency reservation conflicted but no row found.");
                                byte[] existingFingerprint = rs.getBytes(1);
                                existingOperationId = rs.getObject(2, UUID.class);
                                fingerprintMatches = Arrays.equals(existingFingerprint, fingerprintBytes);
                            }
                        }
                        if (!fingerprintMatches)
                            return new ReservationResult(ReservationKind.Mismatch, null, null);
                        // Replay: return the existing operation. The caller fetches its public ref.
                        PublicRef existingRef = getPublicRef(c, tenant.tenantId(), existingOperationId);
                        return new ReservationResult(ReservationKind.Replay, existingOperationId, existingRef);
                    }

                    try (PreparedStatement op = c.prepareStatement(
                            "INSERT INTO operation (tenant_id, operation_id, public_ref, intent_id, intent_version, execution_state) "
                                    + "VALUES (?, ?, ?, ?, ?, 'CREATED')")) {
                        op.setObject(1, tenant.tenantId());
                        op.setObject(2, operationId);
                        op.setString(3, publicRef.value());
                        op.setObject(4, intentId);
                        op.setInt(5, intentVersion);
                        op.executeUpdate();
                    }

                    c.commit();
                    return new ReservationResult(ReservationKind.Created, operationId, publicRef);
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("idempotency reserve failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("idempotency reserve failed", e);
            }
        });
    }

    private static PublicRef getPublicRef(Connection connection, UUID tenantId, UUID operationId) throws SQLException {
        try (PreparedStatement cmd = connection.prepareStatement(
                "SELECT public_ref FROM operation WHERE tenant_id=? AND operation_id=?")) {
            cmd.setObject(1, tenantId);
            cmd.setObject(2, operationId);
            try (ResultSet rs = cmd.executeQuery()) {
                return rs.next() ? PublicRef.parse(rs.getString(1)) : null;
            }
        }
    }

    /** UUIDv7: millisecond timestamp + random bits (RFC 9562). */
    private static UUID uuidV7() {
        byte[] bytes = new byte[16];
        new java.security.SecureRandom().nextBytes(bytes);
        long ms = System.currentTimeMillis();
        bytes[0] = (byte) (ms >>> 40);
        bytes[1] = (byte) (ms >>> 32);
        bytes[2] = (byte) (ms >>> 24);
        bytes[3] = (byte) (ms >>> 16);
        bytes[4] = (byte) (ms >>> 8);
        bytes[5] = (byte) ms;
        bytes[6] = (byte) ((bytes[6] & 0x0F) | 0x70); // version 7
        bytes[8] = (byte) ((bytes[8] & 0x3F) | 0x80); // variant 10
        long msb = 0, lsb = 0;
        for (int i = 0; i < 8; i++) msb = (msb << 8) | (bytes[i] & 0xFF);
        for (int i = 8; i < 16; i++) lsb = (lsb << 8) | (bytes[i] & 0xFF);
        return new UUID(msb, lsb);
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
