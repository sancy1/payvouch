using Npgsql;
using PayVouch.Core.Saga;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>Durable saga step log (PV-10). Append-only step records.</summary>
public sealed class SagaStore
{
    private readonly string _connectionString;

    public SagaStore(string connectionString) => _connectionString = connectionString;

    public async Task CreateSagaAsync(TenantContext tenant, Guid sagaId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "INSERT INTO saga (tenant_id, saga_id, state) VALUES (@t, @s, 'RUNNING')", connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("s", sagaId);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }

    /// <summary>
    /// Records a step transition. Writes the append-only <c>saga_step_event</c> log
    /// (immutable; corrections are new entries) and upserts the current-state
    /// <c>saga_step</c> row. Both in one transaction.
    /// </summary>
    public async Task RecordStepAsync(TenantContext tenant, Guid sagaId, int stepNo, string stepKind, StepStatus status, string? compensationKind = null, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        await using (var evt = new NpgsqlCommand(
            "INSERT INTO saga_step_event (tenant_id, saga_id, step_no, step_kind, status, compensation_kind) VALUES (@t, @s, @n, @k, @st, @ck)",
            connection, transaction))
        {
            evt.Parameters.AddWithValue("t", tenant.TenantId);
            evt.Parameters.AddWithValue("s", sagaId);
            evt.Parameters.AddWithValue("n", stepNo);
            evt.Parameters.AddWithValue("k", stepKind);
            evt.Parameters.AddWithValue("st", status.ToString().ToUpperInvariant());
            evt.Parameters.AddWithValue("ck", (object?)compensationKind ?? DBNull.Value);
            await evt.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await using (var command = new NpgsqlCommand(
            "INSERT INTO saga_step (tenant_id, saga_id, step_no, step_kind, status, compensation_kind) VALUES (@t, @s, @n, @k, @st, @ck) ON CONFLICT (tenant_id, saga_id, step_no) DO UPDATE SET status=@st, updated_at=now()",
            connection, transaction))
        {
            command.Parameters.AddWithValue("t", tenant.TenantId);
            command.Parameters.AddWithValue("s", sagaId);
            command.Parameters.AddWithValue("n", stepNo);
            command.Parameters.AddWithValue("k", stepKind);
            command.Parameters.AddWithValue("st", status.ToString().ToUpperInvariant());
            command.Parameters.AddWithValue("ck", (object?)compensationKind ?? DBNull.Value);
            await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
    }

    public async Task<SagaState> GetStateAsync(TenantContext tenant, Guid sagaId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand("SELECT state FROM saga WHERE tenant_id=@t AND saga_id=@s", connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("s", sagaId);
        var result = await command.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false);
        return result is string s && Enum.TryParse<SagaState>(s, true, out var state) ? state : SagaState.Failed;
    }

    public async Task SetStateAsync(TenantContext tenant, Guid sagaId, SagaState state, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand("UPDATE saga SET state=@st, updated_at=now() WHERE tenant_id=@t AND saga_id=@s", connection);
        command.Parameters.AddWithValue("st", state.ToString().ToUpperInvariant());
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("s", sagaId);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }
}
