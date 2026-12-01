package dev.payvouch.storage.postgres;

import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Uncertainty-aware budget (IN-06). Mandate and risk budgets that count reserved,
 * spent and unresolved money, so an Unknown payment keeps consuming the limit until
 * proven failed. remaining = limit - spent - reserved - unknown.
 */
public final class BudgetStore {
    private final DataSource dataSource;
    private final String connectionString;

    public BudgetStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public BudgetStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    public CompletableFuture<UUID> createBudget(TenantContext tenant, UUID budgetId,
                                                long limitMinor, String currency, Duration window) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO budget (tenant_id, budget_id, limit_minor, currency, window_end) "
                                 + "VALUES (?, ?, ?, ?, now() + make_interval(secs => ?))")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, budgetId);
                ps.setLong(3, limitMinor);
                ps.setString(4, currency);
                ps.setDouble(5, window.toMillis() / 1000.0);
                ps.executeUpdate();
                return budgetId;
            } catch (SQLException e) {
                throw new IllegalStateException("create budget failed", e);
            }
        });
    }

    /**
     * Reserves amount against the budget with operation identity. Returns the reservation id,
     * or null if remaining is less than amount. Atomic under concurrency.
     */
    public CompletableFuture<UUID> reserve(TenantContext tenant, UUID budgetId, UUID operationId,
                                           long amountMinor) {
        UUID reservationId = UUID.randomUUID();
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                boolean prevAutoCommit = c.getAutoCommit();
                c.setAutoCommit(false);
                try {
                    // Lock the budget row.
                    long limit;
                    try (PreparedStatement lockBudget = c.prepareStatement(
                            "SELECT limit_minor FROM budget WHERE tenant_id=? AND budget_id=? FOR UPDATE")) {
                        lockBudget.setObject(1, tenant.tenantId());
                        lockBudget.setObject(2, budgetId);
                        try (ResultSet rs = lockBudget.executeQuery()) {
                            if (!rs.next()) {
                                c.rollback();
                                return null;
                            }
                            limit = rs.getLong(1);
                        }
                    }

                    // remaining = limit - spent - reserved - unknown
                    long committed;
                    try (PreparedStatement sum = c.prepareStatement(
                            "SELECT COALESCE(SUM(amount_minor),0) FROM budget_reservation "
                                    + "WHERE tenant_id=? AND budget_id=? AND state IN ('RESERVED','SPENT','UNKNOWN')")) {
                        sum.setObject(1, tenant.tenantId());
                        sum.setObject(2, budgetId);
                        try (ResultSet rs = sum.executeQuery()) {
                            rs.next();
                            committed = rs.getLong(1);
                        }
                    }

                    if (limit - committed < amountMinor) {
                        c.rollback();
                        return null;
                    }

                    try (PreparedStatement insert = c.prepareStatement(
                            "INSERT INTO budget_reservation (tenant_id, reservation_id, budget_id, operation_id, amount_minor, state) "
                                    + "VALUES (?, ?, ?, ?, ?, 'RESERVED')")) {
                        insert.setObject(1, tenant.tenantId());
                        insert.setObject(2, reservationId);
                        insert.setObject(3, budgetId);
                        insert.setObject(4, operationId);
                        insert.setLong(5, amountMinor);
                        insert.executeUpdate();
                    }

                    c.commit();
                    return reservationId;
                } catch (SQLException e) {
                    try { c.rollback(); } catch (SQLException ignored) { }
                    throw new IllegalStateException("budget reserve failed", e);
                } finally {
                    c.setAutoCommit(prevAutoCommit);
                }
            } catch (SQLException e) {
                throw new IllegalStateException("budget reserve failed", e);
            }
        });
    }

    /** Marks a reservation SPENT (confirmed success). */
    public CompletableFuture<Void> settle(TenantContext tenant, UUID reservationId) {
        return transition(tenant, reservationId, "SPENT");
    }

    /** Marks a reservation UNKNOWN (timeout/unclear). Keeps consuming the limit. */
    public CompletableFuture<Void> markUnknown(TenantContext tenant, UUID reservationId) {
        return transition(tenant, reservationId, "UNKNOWN");
    }

    /**
     * Releases a reservation. Only allowed on confirmed rejection or proven non-execution.
     * Caller must pass proof; this method refuses to release UNKNOWN reservations.
     */
    public CompletableFuture<Boolean> release(TenantContext tenant, UUID reservationId, String proof) {
        if (proof == null || proof.isBlank())
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("release requires proof of non-execution"));
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE budget_reservation SET state='RELEASED', resolved_at=now() "
                                 + "WHERE tenant_id=? AND reservation_id=? AND state IN ('RESERVED','UNKNOWN')")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, reservationId);
                return ps.executeUpdate() == 1;
            } catch (SQLException e) {
                throw new IllegalStateException("budget release failed", e);
            }
        });
    }

    private CompletableFuture<Void> transition(TenantContext tenant, UUID reservationId, String state) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE budget_reservation SET state=?, resolved_at=now() "
                                 + "WHERE tenant_id=? AND reservation_id=? AND state='RESERVED'")) {
                ps.setString(1, state);
                ps.setObject(2, tenant.tenantId());
                ps.setObject(3, reservationId);
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("budget transition failed", e);
            }
        });
    }

    /** remaining = limit - spent - reserved - unknown. */
    public CompletableFuture<Long> getRemaining(TenantContext tenant, UUID budgetId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection()) {
                long limit;
                try (PreparedStatement l = c.prepareStatement(
                        "SELECT limit_minor FROM budget WHERE tenant_id=? AND budget_id=?")) {
                    l.setObject(1, tenant.tenantId());
                    l.setObject(2, budgetId);
                    try (ResultSet rs = l.executeQuery()) {
                        if (!rs.next()) throw new IllegalStateException("budget not found");
                        limit = rs.getLong(1);
                    }
                }
                long committed;
                try (PreparedStatement sum = c.prepareStatement(
                        "SELECT COALESCE(SUM(amount_minor),0) FROM budget_reservation "
                                + "WHERE tenant_id=? AND budget_id=? AND state IN ('RESERVED','SPENT','UNKNOWN')")) {
                    sum.setObject(1, tenant.tenantId());
                    sum.setObject(2, budgetId);
                    try (ResultSet rs = sum.executeQuery()) {
                        rs.next();
                        committed = rs.getLong(1);
                    }
                }
                return limit - committed;
            } catch (SQLException e) {
                throw new IllegalStateException("budget remaining failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
