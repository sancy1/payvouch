package dev.payvouch.storage.postgres;

import dev.payvouch.core.lifecycle.LifecycleDimension;
import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import javax.sql.DataSource;

/**
 * Crash recovery: finds IN_FLIGHT operations whose attempt lease expired (database clock)
 * and marks them UNKNOWN. Never re-dispatches. Idempotent (resumable).
 */
public final class CrashRecoverySweeper {
    private final OperationStore operations;
    private final DataSource dataSource;
    private final String connectionString;

    public CrashRecoverySweeper(OperationStore operations, DataSource dataSource) {
        this.operations = operations;
        this.dataSource = dataSource;
        this.connectionString = null;
    }

    public CrashRecoverySweeper(OperationStore operations, String connectionString) {
        this.operations = operations;
        this.dataSource = null;
        this.connectionString = connectionString;
    }

    /** Lease = call timeout + 30s margin, minimum 60s. */
    public static int leaseSeconds(Duration timeout) {
        return Math.max(60, (int) (timeout.toMillis() / 1000.0 + 30));
    }

    /** Sweeps stale in-flight operations to UNKNOWN for one tenant. Returns the number swept. */
    public CompletableFuture<Integer> sweep(UUID tenantId) {
        if (tenantId == null)
            return CompletableFuture.failedFuture(
                    new IllegalArgumentException("tenantId is required; use sweepAllTenants() for ops sweeps."));
        return sweepInternal(tenantId);
    }

    /** Sweeps stale in-flight operations across all tenants. Ops tooling only. */
    public CompletableFuture<Integer> sweepAllTenants() {
        return sweepInternal(null);
    }

    private CompletableFuture<Integer> sweepInternal(UUID tenantId) {
        return findStale(tenantId).thenCompose(stale -> {
            CompletableFuture<Integer> chain = CompletableFuture.completedFuture(0);
            for (UUID[] pair : stale) {
                UUID tid = pair[0];
                UUID oid = pair[1];
                chain = chain.thenCompose(count -> sweepOne(tid, oid).thenApply(swept -> count + swept));
            }
            return chain;
        });
    }

    private CompletableFuture<Integer> sweepOne(UUID tenantId, UUID operationId) {
        TenantContext tenant = TenantContext.create(tenantId);
        return operations.getOperationState(tenant, operationId).thenCompose(state -> {
            if (state == null || !state.executionState().equals("IN_FLIGHT"))
                return CompletableFuture.completedFuture(0); // someone else finished it
            return operations.transition(tenant, operationId, state.rowVersion(),
                            LifecycleDimension.Execution, "IN_FLIGHT", "timeout_or_unclear",
                            null, null)
                    .thenApply(x -> 1)
                    .exceptionally(ex -> {
                        // Stale worker cannot write: another worker transitioned first.
                        if (ex instanceof ConcurrencyException
                                || (ex.getCause() instanceof ConcurrencyException))
                            return 0;
                        throw ex instanceof RuntimeException re ? re
                                : new IllegalStateException(ex);
                    });
        });
    }

    private CompletableFuture<List<UUID[]>> findStale(UUID tenantId) {
        return CompletableFuture.supplyAsync(() -> {
            String sql = "SELECT o.tenant_id, o.operation_id "
                    + "FROM operation o "
                    + "JOIN LATERAL ("
                    + "    SELECT lease_expires_at FROM attempt a "
                    + "    WHERE a.tenant_id=o.tenant_id AND a.operation_id=o.operation_id "
                    + "    ORDER BY attempt_no DESC LIMIT 1"
                    + ") a ON true "
                    + "WHERE o.execution_state='IN_FLIGHT' AND a.lease_expires_at < now()";
            boolean filterTenant = tenantId != null;
            if (filterTenant) sql += " AND o.tenant_id=?";
            List<UUID[]> stale = new ArrayList<>();
            try (Connection c = openConnection();
                 PreparedStatement ps = c.prepareStatement(sql)) {
                if (filterTenant) ps.setObject(1, tenantId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        stale.add(new UUID[]{rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)});
                    }
                }
            } catch (SQLException e) {
                throw new IllegalStateException("stale sweep query failed", e);
            }
            return stale;
        });
    }

    private Connection openConnection() throws SQLException {
        if (dataSource != null) return dataSource.getConnection();
        return DriverManager.getConnection(connectionString);
    }
}
