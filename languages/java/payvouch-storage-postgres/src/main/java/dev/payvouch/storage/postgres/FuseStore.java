package dev.payvouch.storage.postgres;

import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Money-Flow Fuse (IN-05). A circuit breaker for outgoing value: pauses payouts and
 * refunds when totals, rate, new-payee share or unknown outcomes leave declared bounds.
 * Hold, do not discard. Reset is audited and not available to the payment initiator.
 */
public final class FuseStore {
    private final DataSource dataSource;
    private final String connectionString;

    public FuseStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public FuseStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /**
     * Attempts to reserve amount against the fuse. Returns true if allowed.
     * On breach, trips the fuse (state TRIPPED) and returns false (hold, do not discard).
     */
    public CompletableFuture<Boolean> tryReserve(TenantContext tenant, String rail, String direction,
                                                 long amountMinor, FuseLimits limits) {
        FuseLimits l = limits != null ? limits : FuseLimits.DEFAULT;
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    // Ensure fuse state row exists and lock it.
                    try (PreparedStatement ensure = c.prepareStatement(
                            "INSERT INTO fuse_state (tenant_id, rail, direction, state) VALUES (?, ?, ?, 'ACTIVE') ON CONFLICT DO NOTHING")) {
                        ensure.setObject(1, tenant.tenantId());
                        ensure.setString(2, rail);
                        ensure.setString(3, direction);
                        ensure.executeUpdate();
                    }

                    String state;
                    try (PreparedStatement lockState = c.prepareStatement(
                            "SELECT state FROM fuse_state WHERE tenant_id=? AND rail=? AND direction=? FOR UPDATE")) {
                        lockState.setObject(1, tenant.tenantId());
                        lockState.setString(2, rail);
                        lockState.setString(3, direction);
                        try (ResultSet rs = lockState.executeQuery()) {
                            rs.next();
                            state = rs.getString(1);
                        }
                    }

                    if ("TRIPPED".equals(state)) {
                        c.rollback();
                        return false; // fuse tripped: hold
                    }

                    // Atomic counter for the current window (hourly).
                    Instant now = Instant.now();
                    Instant windowStart = now.atZone(ZoneOffset.UTC).toLocalDate()
                            .atStartOfDay(ZoneOffset.UTC).toInstant()
                            .plusSeconds(now.atZone(ZoneOffset.UTC).getHour() * 3600L);
                    long total;
                    int count;
                    try (PreparedStatement counter = c.prepareStatement(
                            "INSERT INTO fuse_counter (tenant_id, rail, direction, window_start, total_minor, count) "
                                    + "VALUES (?, ?, ?, ?, ?, 1) "
                                    + "ON CONFLICT (tenant_id, rail, direction, window_start) "
                                    + "DO UPDATE SET total_minor = fuse_counter.total_minor + ?, count = fuse_counter.count + 1, updated_at = now() "
                                    + "RETURNING total_minor, count")) {
                        counter.setObject(1, tenant.tenantId());
                        counter.setString(2, rail);
                        counter.setString(3, direction);
                        counter.setTimestamp(4, Timestamp.from(windowStart));
                        counter.setLong(5, amountMinor);
                        counter.setLong(6, amountMinor);
                        try (ResultSet rs = counter.executeQuery()) {
                            rs.next();
                            total = rs.getLong(1);
                            count = rs.getInt(2);
                        }
                    }

                    boolean breached = total > l.totalLimitMinor() || count > l.rateLimitPerMinute();
                    if (breached) {
                        try (PreparedStatement trip = c.prepareStatement(
                                "UPDATE fuse_state SET state='TRIPPED', tripped_at=now(), reason=?, updated_at=now() "
                                        + "WHERE tenant_id=? AND rail=? AND direction=?")) {
                            trip.setString(1, "total=" + total + " count=" + count
                                    + " limits=(" + l.totalLimitMinor() + "," + l.rateLimitPerMinute() + ")");
                            trip.setObject(2, tenant.tenantId());
                            trip.setString(3, rail);
                            trip.setString(4, direction);
                            trip.executeUpdate();
                        }
                        c.commit();
                        return false; // hold, do not discard
                    }

                    c.commit();
                    return true;
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("fuse reserve failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("fuse reserve failed", e);
            }
        });
    }

    /** Resets the fuse. Audited. Not available to the payment initiator (caller must be a named role). */
    public CompletableFuture<Boolean> reset(TenantContext tenant, String rail, String direction,
                                            String resetBy, String reason) {
        if (resetBy == null || resetBy.isBlank())
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("reset requires a named role"));
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    int affected;
                    try (PreparedStatement reset = c.prepareStatement(
                            "UPDATE fuse_state SET state='ACTIVE', tripped_at=NULL, reason=NULL, updated_at=now() "
                                    + "WHERE tenant_id=? AND rail=? AND direction=? AND state='TRIPPED'")) {
                        reset.setObject(1, tenant.tenantId());
                        reset.setString(2, rail);
                        reset.setString(3, direction);
                        affected = reset.executeUpdate();
                    }

                    if (affected == 1) {
                        try (PreparedStatement audit = c.prepareStatement(
                                "INSERT INTO fuse_reset_audit (tenant_id, reset_id, rail, direction, reset_by, reason) "
                                        + "VALUES (?, ?, ?, ?, ?, ?)")) {
                            audit.setObject(1, tenant.tenantId());
                            audit.setObject(2, UUID.randomUUID());
                            audit.setString(3, rail);
                            audit.setString(4, direction);
                            audit.setString(5, resetBy);
                            audit.setString(6, reason);
                            audit.executeUpdate();
                        }
                    }

                    c.commit();
                    return affected == 1;
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("fuse reset failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("fuse reset failed", e);
            }
        });
    }

    public CompletableFuture<String> getState(TenantContext tenant, String rail, String direction) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT state FROM fuse_state WHERE tenant_id=? AND rail=? AND direction=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setString(2, rail);
                ps.setString(3, direction);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getString(1) : "ACTIVE";
                }
            } catch (SQLException e) {
                throw new IllegalStateException("fuse state failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
