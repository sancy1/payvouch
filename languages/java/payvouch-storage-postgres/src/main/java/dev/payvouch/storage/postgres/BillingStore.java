package dev.payvouch.storage.postgres;

import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Durable billing schedule store (PV-53). Schedules carry the consent reference
 * required before merchant-initiated charges.
 */
public final class BillingStore {
    private final DataSource dataSource;
    private final String connectionString;

    public BillingStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public BillingStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    public CompletableFuture<UUID> create(TenantContext tenant, String customerRef, String payeeRef,
                                          long amountMinor, String currency, String frequency,
                                          Date startDate, String consentRef) {
        if (amountMinor <= 0)
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("amount must be positive"));
        UUID scheduleId = UUID.randomUUID();
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO billing_schedule (tenant_id, schedule_id, customer_ref, payee_ref, "
                                 + "amount_minor, currency, frequency, start_date, consent_ref, status) "
                                 + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'ACTIVE')")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, scheduleId);
                ps.setString(3, customerRef);
                ps.setString(4, payeeRef);
                ps.setLong(5, amountMinor);
                ps.setString(6, currency);
                ps.setString(7, frequency);
                ps.setDate(8, startDate);
                if (consentRef != null) ps.setString(9, consentRef);
                else ps.setNull(9, Types.VARCHAR);
                ps.executeUpdate();
                return scheduleId;
            } catch (SQLException e) {
                throw new IllegalStateException("create billing schedule failed", e);
            }
        });
    }

    public CompletableFuture<StoredBillingSchedule> get(TenantContext tenant, UUID scheduleId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT schedule_id, customer_ref, payee_ref, amount_minor, currency, frequency, "
                                 + "start_date, consent_ref, status FROM billing_schedule "
                                 + "WHERE tenant_id=? AND schedule_id=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, scheduleId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return null;
                    return map(rs, tenant.tenantId());
                }
            } catch (SQLException e) {
                throw new IllegalStateException("get billing schedule failed", e);
            }
        });
    }

    public CompletableFuture<List<StoredBillingSchedule>> list(TenantContext tenant) {
        return CompletableFuture.supplyAsync(() -> {
            List<StoredBillingSchedule> list = new ArrayList<>();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT schedule_id, customer_ref, payee_ref, amount_minor, currency, frequency, "
                                 + "start_date, consent_ref, status FROM billing_schedule "
                                 + "WHERE tenant_id=? ORDER BY created_at")) {
                ps.setObject(1, tenant.tenantId());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) list.add(map(rs, tenant.tenantId()));
                }
            } catch (SQLException e) {
                throw new IllegalStateException("list billing schedules failed", e);
            }
            return list;
        });
    }

    /** Suspends or cancels a schedule. */
    public CompletableFuture<Boolean> setStatus(TenantContext tenant, UUID scheduleId, String status) {
        if (!"ACTIVE".equals(status) && !"SUSPENDED".equals(status) && !"CANCELLED".equals(status))
            return CompletableFuture.failedFuture(new IllegalArgumentException("invalid status"));
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE billing_schedule SET status=? WHERE tenant_id=? AND schedule_id=?")) {
                ps.setString(1, status);
                ps.setObject(2, tenant.tenantId());
                ps.setObject(3, scheduleId);
                return ps.executeUpdate() == 1;
            } catch (SQLException e) {
                throw new IllegalStateException("set billing status failed", e);
            }
        });
    }

    private static StoredBillingSchedule map(ResultSet rs, UUID tenantId) throws SQLException {
        return new StoredBillingSchedule(rs.getObject(1, UUID.class), tenantId,
                rs.getString(2), rs.getString(3), rs.getLong(4), rs.getString(5), rs.getString(6),
                rs.getDate(7), rs.getString(8), rs.getString(9));
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
