using Npgsql;
using PayVouch.Core.Lifecycle;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Crash recovery: finds IN_FLIGHT operations whose attempt lease expired (database clock)
/// and marks them UNKNOWN. Never re-dispatches. Idempotent (resumable).
/// </summary>
public sealed class CrashRecoverySweeper
{
    private readonly OperationStore _operations;
    private readonly string _connectionString;

    public CrashRecoverySweeper(OperationStore operations, string connectionString)
    {
        _operations = operations;
        _connectionString = connectionString;
    }

    /// <summary>Lease = call timeout + 30s margin, minimum 60s.</summary>
    public static int LeaseSeconds(TimeSpan timeout) =>
        Math.Max(60, (int)(timeout.TotalSeconds + 30));

    /// <summary>Sweeps stale in-flight operations to UNKNOWN. Returns the number swept.</summary>
    public async Task<int> SweepAsync(Guid? tenantId = null, CancellationToken cancellationToken = default)
    {
        var stale = new List<(Guid TenantId, Guid OperationId)>();
        await using (var connection = new NpgsqlConnection(_connectionString))
        {
            await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
            var sql = """
                SELECT o.tenant_id, o.operation_id
                FROM operation o
                JOIN LATERAL (
                    SELECT lease_expires_at FROM attempt a
                    WHERE a.tenant_id=o.tenant_id AND a.operation_id=o.operation_id
                    ORDER BY attempt_no DESC LIMIT 1
                ) a ON true
                WHERE o.execution_state='IN_FLIGHT' AND a.lease_expires_at < now()
                """;
            if (tenantId is not null) sql += " AND o.tenant_id=@t";
            await using var command = new NpgsqlCommand(sql, connection);
            if (tenantId is not null) command.Parameters.AddWithValue("t", tenantId.Value);
            await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
                stale.Add((reader.GetGuid(0), reader.GetGuid(1)));
        }

        var swept = 0;
        foreach (var (tid, oid) in stale)
        {
            var tenant = TenantContext.Create(tid);
            var state = await _operations.GetOperationStateAsync(tenant, oid, cancellationToken).ConfigureAwait(false);
            if (state is null || state.ExecutionState != "IN_FLIGHT") continue; // someone else finished it
            try
            {
                await _operations.TransitionAsync(tenant, oid, state.RowVersion, LifecycleDimension.Execution,
                    "IN_FLIGHT", "timeout_or_unclear", cancellationToken: cancellationToken).ConfigureAwait(false);
                swept++;
            }
            catch (ConcurrencyException)
            {
                // Stale worker cannot write: another worker transitioned first.
            }
        }
        return swept;
    }
}
