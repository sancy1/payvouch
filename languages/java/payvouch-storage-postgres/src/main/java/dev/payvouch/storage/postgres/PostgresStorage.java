package dev.payvouch.storage.postgres;

import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;

/**
 * Storage port for PostgreSQL. Every operation requires a tenant context (INV-14).
 * Work runs inside a transaction; commit happens only if work completes normally.
 */
public interface PostgresStorage {

    /** Unit of work executed inside a transaction on the given connection. */
    @FunctionalInterface
    interface SqlWork<T> {
        T apply(Connection connection) throws SQLException;
    }

    /**
     * Executes work inside a transaction. The connection has autoCommit=false;
     * the transaction is committed on success and rolled back on exception.
     */
    <T> CompletableFuture<T> execute(TenantContext tenant, SqlWork<T> work);
}
