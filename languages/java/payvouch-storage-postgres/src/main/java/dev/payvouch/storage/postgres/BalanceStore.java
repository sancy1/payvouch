package dev.payvouch.storage.postgres;

import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Balances, holds and double-spend protection (PV-15, PV-07). Holds reserve funds
 * atomically with row locks; concurrent withdrawals never overdraw. Unknown keeps
 * its hold: release is refused while the linked operation is UNKNOWN.
 */
public final class BalanceStore {
    private final DataSource dataSource;
    private final String connectionString;

    public BalanceStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public BalanceStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    public CompletableFuture<BalanceProjection> get(TenantContext tenant, UUID accountId, String currency) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT settled, pending, reserved FROM balance_projection WHERE tenant_id=? AND account_id=? AND currency=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, accountId);
                ps.setString(3, currency);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return new BalanceProjection(0, 0, 0);
                    return new BalanceProjection(rs.getLong(1), rs.getLong(2), rs.getLong(3));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("balance get failed", e);
            }
        });
    }

    /** Rebuilds the projection from the ledger (settled) and active holds (reserved). */
    public CompletableFuture<Void> rebuild(TenantContext tenant, UUID accountId, String currency) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    long settled;
                    try (PreparedStatement s = c.prepareStatement(
                            "SELECT COALESCE(SUM(amount_minor),0) FROM ledger_line WHERE tenant_id=? AND account_id=? AND currency=?")) {
                        s.setObject(1, tenant.tenantId());
                        s.setObject(2, accountId);
                        s.setString(3, currency);
                        try (ResultSet rs = s.executeQuery()) {
                            rs.next();
                            settled = rs.getLong(1);
                        }
                    }

                    long reserved;
                    try (PreparedStatement r = c.prepareStatement(
                            "SELECT COALESCE(SUM(amount_minor),0) FROM hold WHERE tenant_id=? AND account_id=? AND currency=? AND state='ACTIVE' AND expires_at > now()")) {
                        r.setObject(1, tenant.tenantId());
                        r.setObject(2, accountId);
                        r.setString(3, currency);
                        try (ResultSet rs = r.executeQuery()) {
                            rs.next();
                            reserved = rs.getLong(1);
                        }
                    }

                    try (PreparedStatement upsert = c.prepareStatement(
                            "INSERT INTO balance_projection (tenant_id, account_id, currency, settled, pending, reserved) "
                                    + "VALUES (?, ?, ?, ?, 0, ?) "
                                    + "ON CONFLICT (tenant_id, account_id, currency) DO UPDATE SET settled=?, reserved=?, updated_at=now()")) {
                        upsert.setObject(1, tenant.tenantId());
                        upsert.setObject(2, accountId);
                        upsert.setString(3, currency);
                        upsert.setLong(4, settled);
                        upsert.setLong(5, reserved);
                        upsert.setLong(6, settled);
                        upsert.setLong(7, reserved);
                        upsert.executeUpdate();
                    }
                    c.commit();
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("balance rebuild failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("balance rebuild failed", e);
            }
        });
    }

    /**
     * Places a hold: reserves amount if available >= amount. Row lock on the projection
     * serializes concurrent holds. Returns the hold id, or null if insufficient funds.
     */
    public CompletableFuture<UUID> hold(TenantContext tenant, UUID accountId, long amountMinor,
                                        String currency, UUID operationId, Duration ttl) {
        UUID holdId = UUID.randomUUID();
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    // Ensure projection row exists, then lock it.
                    try (PreparedStatement ensure = c.prepareStatement(
                            "INSERT INTO balance_projection (tenant_id, account_id, currency) VALUES (?, ?, ?) ON CONFLICT DO NOTHING")) {
                        ensure.setObject(1, tenant.tenantId());
                        ensure.setObject(2, accountId);
                        ensure.setString(3, currency);
                        ensure.executeUpdate();
                    }

                    long settled, pending, reserved;
                    try (PreparedStatement lockRow = c.prepareStatement(
                            "SELECT settled, pending, reserved FROM balance_projection WHERE tenant_id=? AND account_id=? AND currency=? FOR UPDATE")) {
                        lockRow.setObject(1, tenant.tenantId());
                        lockRow.setObject(2, accountId);
                        lockRow.setString(3, currency);
                        try (ResultSet rs = lockRow.executeQuery()) {
                            rs.next();
                            settled = rs.getLong(1);
                            pending = rs.getLong(2);
                            reserved = rs.getLong(3);
                        }
                    }

                    if (settled - pending - reserved < amountMinor) {
                        c.rollback();
                        return null;
                    }

                    try (PreparedStatement update = c.prepareStatement(
                            "UPDATE balance_projection SET reserved = reserved + ?, updated_at=now() WHERE tenant_id=? AND account_id=? AND currency=?")) {
                        update.setLong(1, amountMinor);
                        update.setObject(2, tenant.tenantId());
                        update.setObject(3, accountId);
                        update.setString(4, currency);
                        update.executeUpdate();
                    }

                    try (PreparedStatement insert = c.prepareStatement(
                            "INSERT INTO hold (tenant_id, hold_id, account_id, operation_id, amount_minor, currency, state, expires_at) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', now() + make_interval(secs => ?))")) {
                        insert.setObject(1, tenant.tenantId());
                        insert.setObject(2, holdId);
                        insert.setObject(3, accountId);
                        if (operationId != null) insert.setObject(4, operationId);
                        else insert.setNull(4, Types.OTHER);
                        insert.setLong(5, amountMinor);
                        insert.setString(6, currency);
                        insert.setDouble(7, ttl.toMillis() / 1000.0);
                        insert.executeUpdate();
                    }

                    c.commit();
                    return holdId;
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("hold failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("hold failed", e);
            }
        });
    }

    /** Captures a hold (settles it). Returns false if not active. */
    public CompletableFuture<Boolean> capture(TenantContext tenant, UUID holdId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    UUID accountId;
                    String currency;
                    long amount;
                    try (PreparedStatement select = c.prepareStatement(
                            "SELECT account_id, currency, amount_minor FROM hold WHERE tenant_id=? AND hold_id=? AND state='ACTIVE' FOR UPDATE")) {
                        select.setObject(1, tenant.tenantId());
                        select.setObject(2, holdId);
                        try (ResultSet rs = select.executeQuery()) {
                            if (!rs.next()) {
                                c.rollback();
                                return false;
                            }
                            accountId = rs.getObject(1, UUID.class);
                            currency = rs.getString(2);
                            amount = rs.getLong(3);
                        }
                    }

                    try (PreparedStatement mark = c.prepareStatement(
                            "UPDATE hold SET state='CAPTURED', resolved_at=now() WHERE tenant_id=? AND hold_id=?")) {
                        mark.setObject(1, tenant.tenantId());
                        mark.setObject(2, holdId);
                        mark.executeUpdate();
                    }
                    try (PreparedStatement proj = c.prepareStatement(
                            "UPDATE balance_projection SET reserved = reserved - ?, updated_at=now() WHERE tenant_id=? AND account_id=? AND currency=?")) {
                        proj.setLong(1, amount);
                        proj.setObject(2, tenant.tenantId());
                        proj.setObject(3, accountId);
                        proj.setString(4, currency);
                        proj.executeUpdate();
                    }
                    c.commit();
                    return true;
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("capture failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("capture failed", e);
            }
        });
    }

    /**
     * Releases a hold. Refused while the linked operation is UNKNOWN (constraint:
     * no release of an Unknown hold on timeout).
     */
    public CompletableFuture<Boolean> release(TenantContext tenant, UUID holdId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    UUID accountId;
                    String currency;
                    long amount;
                    UUID operationId;
                    try (PreparedStatement select = c.prepareStatement(
                            "SELECT account_id, currency, amount_minor, operation_id FROM hold WHERE tenant_id=? AND hold_id=? AND state='ACTIVE' FOR UPDATE")) {
                        select.setObject(1, tenant.tenantId());
                        select.setObject(2, holdId);
                        try (ResultSet rs = select.executeQuery()) {
                            if (!rs.next()) {
                                c.rollback();
                                return false;
                            }
                            accountId = rs.getObject(1, UUID.class);
                            currency = rs.getString(2);
                            amount = rs.getLong(3);
                            operationId = rs.getObject(4, UUID.class);
                        }
                    }

                    if (operationId != null) {
                        String state;
                        try (PreparedStatement check = c.prepareStatement(
                                "SELECT execution_state FROM operation WHERE tenant_id=? AND operation_id=?")) {
                            check.setObject(1, tenant.tenantId());
                            check.setObject(2, operationId);
                            try (ResultSet rs = check.executeQuery()) {
                                state = rs.next() ? rs.getString(1) : null;
                            }
                        }
                        if ("UNKNOWN".equals(state)) {
                            c.rollback();
                            return false; // Unknown keeps its hold
                        }
                    }

                    try (PreparedStatement mark = c.prepareStatement(
                            "UPDATE hold SET state='RELEASED', resolved_at=now() WHERE tenant_id=? AND hold_id=?")) {
                        mark.setObject(1, tenant.tenantId());
                        mark.setObject(2, holdId);
                        mark.executeUpdate();
                    }
                    try (PreparedStatement proj = c.prepareStatement(
                            "UPDATE balance_projection SET reserved = reserved - ?, updated_at=now() WHERE tenant_id=? AND account_id=? AND currency=?")) {
                        proj.setLong(1, amount);
                        proj.setObject(2, tenant.tenantId());
                        proj.setObject(3, accountId);
                        proj.setString(4, currency);
                        proj.executeUpdate();
                    }
                    c.commit();
                    return true;
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("release failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("release failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
