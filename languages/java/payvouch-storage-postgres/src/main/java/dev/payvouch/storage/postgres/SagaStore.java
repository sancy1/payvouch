package dev.payvouch.storage.postgres;

import dev.payvouch.core.saga.SagaState;
import dev.payvouch.core.saga.StepStatus;
import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/** Durable saga step log (PV-10). Append-only step records. */
public final class SagaStore {
    private final DataSource dataSource;
    private final String connectionString;

    public SagaStore(DataSource dataSource) {
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public SagaStore(String connectionString) {
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    public CompletableFuture<Void> createSaga(TenantContext tenant, UUID sagaId) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO saga (tenant_id, saga_id, state) VALUES (?, ?, 'RUNNING')")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, sagaId);
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("create saga failed", e);
            }
        });
    }

    public CompletableFuture<Void> recordStep(TenantContext tenant, UUID sagaId, int stepNo,
                                              String stepKind, StepStatus status, String compensationKind) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "INSERT INTO saga_step (tenant_id, saga_id, step_no, step_kind, status, compensation_kind) "
                                 + "VALUES (?, ?, ?, ?, ?, ?) "
                                 + "ON CONFLICT (tenant_id, saga_id, step_no) DO UPDATE SET status=?, updated_at=now()")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, sagaId);
                ps.setInt(3, stepNo);
                ps.setString(4, stepKind);
                String statusStr = status.name().toUpperCase(Locale.ROOT);
                ps.setString(5, statusStr);
                if (compensationKind != null) ps.setString(6, compensationKind);
                else ps.setNull(6, Types.VARCHAR);
                ps.setString(7, statusStr);
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("record step failed", e);
            }
        });
    }

    public CompletableFuture<SagaState> getState(TenantContext tenant, UUID sagaId) {
        return CompletableFuture.supplyAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "SELECT state FROM saga WHERE tenant_id=? AND saga_id=?")) {
                ps.setObject(1, tenant.tenantId());
                ps.setObject(2, sagaId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) return SagaState.FAILED;
                    String s = rs.getString(1);
                    try {
                        return SagaState.valueOf(s.toUpperCase(Locale.ROOT));
                    } catch (IllegalArgumentException e) {
                        return SagaState.FAILED;
                    }
                }
            } catch (SQLException e) {
                throw new IllegalStateException("get saga state failed", e);
            }
        });
    }

    public CompletableFuture<Void> setState(TenantContext tenant, UUID sagaId, SagaState state) {
        return CompletableFuture.runAsync(() -> {
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(
                         "UPDATE saga SET state=?, updated_at=now() WHERE tenant_id=? AND saga_id=?")) {
                ps.setString(1, state.name().toUpperCase(Locale.ROOT));
                ps.setObject(2, tenant.tenantId());
                ps.setObject(3, sagaId);
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new IllegalStateException("set saga state failed", e);
            }
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
