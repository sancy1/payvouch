package dev.payvouch.storage.postgres;

import dev.payvouch.core.permits.Permit;
import dev.payvouch.core.permits.PermitEvidenceKind;
import dev.payvouch.core.permits.PermitPolicy;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Execution Permit store (specification/permit.md). At most one unconsumed permit per
 * operation; consumption and the new attempt commit in one transaction.
 */
public final class PermitStore {
    private final DataSource dataSource;
    private final String connectionString;

    public PermitStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public PermitStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /** Issues a permit if the profile and evidence kind allow it. Returns null if not allowed. */
    public CompletableFuture<Permit> issue(TenantContext tenant, UUID operationId, byte[] intentDigest,
                                           long amountMinor, String currency, String providerId,
                                           PermitEvidenceKind evidenceKind, String evidenceRef,
                                           ProviderProfile profile, Instant expiresAt) {
        if (!PermitPolicy.canIssue(profile, evidenceKind, Instant.now()))
            return CompletableFuture.completedFuture(null);

        Permit permit = new Permit(UUID.randomUUID(), tenant.tenantId(), operationId, intentDigest,
                amountMinor, currency, providerId, evidenceKind, evidenceRef, expiresAt, null, null);
        String evidenceJson = "{\"kind\":\"" + evidenceKind.name() + "\",\"ref\":\"" + escapeJson(evidenceRef) + "\"}";

        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO execution_permit "
                                 + "(tenant_id, permit_id, operation_id, intent_digest, provider_id, evidence, expires_at, amount_minor, currency) "
                                 + "VALUES (?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?)")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, permit.permitId());
                ps.setObject(3, operationId);
                ps.setBytes(4, intentDigest);
                ps.setString(5, providerId);
                ps.setString(6, evidenceJson);
                ps.setTimestamp(7, Timestamp.from(expiresAt));
                ps.setLong(8, amountMinor);
                ps.setString(9, currency);
                ps.executeUpdate();
                return permit;
            } catch (SQLException e) {
                if ("23505".equals(e.getSQLState()))
                    return null; // one_open_permit: an open permit already exists
                throw new IllegalStateException("permit issue failed", e);
            }
        });
    }

    /**
     * Consumes a permit and creates the new attempt in one transaction.
     * Throws IllegalStateException if the permit is missing, expired, consumed, revoked,
     * or bound to different operation/intent/amount/currency/provider.
     */
    public CompletableFuture<PermitConsumption> consume(TenantContext tenant, UUID permitId,
                                                        UUID operationId, byte[] intentDigest,
                                                        long amountMinor, String currency,
                                                        String providerId, String providerRequestRef) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    UUID permitOperationId;
                    byte[] permitDigest;
                    String permitProvider;
                    Instant expiresAt;
                    Instant consumedAt;
                    Instant revokedAt;
                    Long permitAmount;
                    String permitCurrency;

                    try (PreparedStatement select = c.prepareStatement(
                            "SELECT operation_id, intent_digest, provider_id, expires_at, consumed_at, revoked_at, amount_minor, currency "
                                    + "FROM execution_permit WHERE tenant_id=? AND permit_id=? FOR UPDATE")) {
                        select.setObject(1, tenant.tenantId());
                        select.setObject(2, permitId);
                        try (ResultSet rs = select.executeQuery()) {
                            if (!rs.next())
                                throw new IllegalStateException("permit not found");
                            permitOperationId = rs.getObject(1, UUID.class);
                            permitDigest = rs.getBytes(2);
                            permitProvider = rs.getString(3);
                            expiresAt = rs.getTimestamp(4).toInstant();
                            Timestamp consumedTs = rs.getTimestamp(5);
                            consumedAt = consumedTs != null ? consumedTs.toInstant() : null;
                            Timestamp revokedTs = rs.getTimestamp(6);
                            revokedAt = revokedTs != null ? revokedTs.toInstant() : null;
                            long amt = rs.getLong(7);
                            permitAmount = rs.wasNull() ? null : amt;
                            permitCurrency = rs.getString(8);
                        }
                    }

                    if (!permitOperationId.equals(operationId))
                        throw new IllegalStateException("permit bound to a different operation");
                    if (!Arrays.equals(permitDigest, intentDigest))
                        throw new IllegalStateException("permit bound to a different intent digest");
                    if (!permitProvider.equals(providerId))
                        throw new IllegalStateException("permit bound to a different provider");
                    if (permitAmount != null && permitAmount != amountMinor)
                        throw new IllegalStateException("permit bound to a different amount");
                    if (permitCurrency != null && !permitCurrency.equals(currency))
                        throw new IllegalStateException("permit bound to a different currency");
                    if (consumedAt != null)
                        throw new IllegalStateException("permit already consumed");
                    if (revokedAt != null)
                        throw new IllegalStateException("permit revoked");
                    if (!expiresAt.isAfter(Instant.now()))
                        throw new IllegalStateException("permit expired");

                    int affected;
                    try (PreparedStatement consume = c.prepareStatement(
                            "UPDATE execution_permit SET consumed_at=now() WHERE tenant_id=? AND permit_id=? AND consumed_at IS NULL")) {
                        consume.setObject(1, tenant.tenantId());
                        consume.setObject(2, permitId);
                        affected = consume.executeUpdate();
                    }
                    if (affected != 1)
                        throw new IllegalStateException("permit already consumed");

                    int attemptNo;
                    long fencingToken;
                    try (PreparedStatement next = c.prepareStatement(
                            "SELECT COALESCE(MAX(attempt_no),0)+1 FROM attempt WHERE tenant_id=? AND operation_id=?")) {
                        next.setObject(1, tenant.tenantId());
                        next.setObject(2, operationId);
                        try (ResultSet rs = next.executeQuery()) {
                            rs.next();
                            attemptNo = rs.getInt(1);
                        }
                    }
                    try (PreparedStatement fence = c.prepareStatement(
                            "SELECT COALESCE(MAX(fencing_token),0)+1 FROM attempt WHERE tenant_id=? AND operation_id=?")) {
                        fence.setObject(1, tenant.tenantId());
                        fence.setObject(2, operationId);
                        try (ResultSet rs = fence.executeQuery()) {
                            rs.next();
                            fencingToken = rs.getLong(1);
                        }
                    }

                    try (PreparedStatement insert = c.prepareStatement(
                            "INSERT INTO attempt (tenant_id, operation_id, attempt_no, provider_id, provider_request_ref, dispatch_state, fencing_token) "
                                    + "VALUES (?, ?, ?, ?, ?, 'PREPARED', ?)")) {
                        insert.setObject(1, tenant.tenantId());
                        insert.setObject(2, operationId);
                        insert.setInt(3, attemptNo);
                        insert.setString(4, providerId);
                        insert.setString(5, providerRequestRef);
                        insert.setLong(6, fencingToken);
                        insert.executeUpdate();
                    }

                    c.commit();
                    return new PermitConsumption(permitId, operationId, attemptNo, fencingToken);
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("permit consume failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("permit consume failed", e);
            }
        });
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        return sb.toString();
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
