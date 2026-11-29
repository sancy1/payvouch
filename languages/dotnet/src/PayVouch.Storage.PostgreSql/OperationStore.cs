using System.Text.Json;
using Npgsql;
using NpgsqlTypes;
using PayVouch.Core.Lifecycle;
using PayVouch.Core.Operations;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>Thrown when an optimistic-concurrency check fails (lost update).</summary>
public sealed class ConcurrencyException : Exception
{
    public ConcurrencyException(string message) : base(message) { }
}

/// <summary>Stores operations and attempts; resolves any stored reference to one operation within a tenant.</summary>
public sealed class OperationStore
{
    private readonly string _connectionString;

    public OperationStore(string connectionString) => _connectionString = connectionString;

    public async Task SaveOperationAsync(Operation operation, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            """
            INSERT INTO operation (tenant_id, operation_id, public_ref, intent_id, intent_version, execution_state)
            VALUES (@t, @o, @r, @i, @v, @s)
            """, connection);
        command.Parameters.AddWithValue("t", operation.TenantId);
        command.Parameters.AddWithValue("o", operation.OperationId);
        command.Parameters.AddWithValue("r", operation.PublicRef.Value);
        command.Parameters.AddWithValue("i", operation.IntentId);
        command.Parameters.AddWithValue("v", operation.IntentVersion);
        command.Parameters.AddWithValue("s", operation.State.ToStorageString());
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }

    public async Task SaveAttemptAsync(Attempt attempt, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            """
            INSERT INTO attempt (tenant_id, operation_id, attempt_no, provider_id, provider_request_ref, provider_ref, dispatch_state, fencing_token, lease_expires_at)
            VALUES (@t, @o, @n, @p, @pr, @pref, @d, @f, CASE WHEN @ls IS NULL THEN NULL ELSE now() + make_interval(secs => @ls) END)
            """, connection);
        command.Parameters.AddWithValue("t", attempt.TenantId);
        command.Parameters.AddWithValue("o", attempt.OperationId);
        command.Parameters.AddWithValue("n", attempt.AttemptNo);
        command.Parameters.AddWithValue("p", attempt.ProviderId);
        command.Parameters.AddWithValue("pr", attempt.ProviderRequestRef);
        command.Parameters.AddWithValue("pref", (object?)attempt.ProviderRef ?? DBNull.Value);
        command.Parameters.AddWithValue("d", attempt.DispatchState);
        command.Parameters.AddWithValue("f", attempt.FencingToken);
        command.Parameters.Add(new NpgsqlParameter("ls", NpgsqlDbType.Integer) { Value = (object?)attempt.LeaseSeconds ?? DBNull.Value });
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }

    public async Task<Operation?> ResolveByPublicRefAsync(TenantContext tenant, string publicRef, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT operation_id, public_ref, intent_id, intent_version, execution_state FROM operation WHERE tenant_id=@t AND public_ref=@r",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("r", publicRef);
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) return null;
        return new Operation(reader.GetGuid(0), PublicRef.Parse(reader.GetString(1)), tenant.TenantId,
            reader.GetGuid(2), reader.GetInt32(3), ExecutionStateExtensions.FromStorageString(reader.GetString(4)));
    }

    public async Task<Operation?> ResolveByProviderRequestRefAsync(TenantContext tenant, string providerId, string providerRequestRef, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            """
            SELECT o.operation_id, o.public_ref, o.intent_id, o.intent_version, o.execution_state
            FROM operation o
            JOIN attempt a ON a.tenant_id = o.tenant_id AND a.operation_id = o.operation_id
            WHERE a.tenant_id=@t AND a.provider_id=@p AND a.provider_request_ref=@r
            """, connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("p", providerId);
        command.Parameters.AddWithValue("r", providerRequestRef);
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) return null;
        return new Operation(reader.GetGuid(0), PublicRef.Parse(reader.GetString(1)), tenant.TenantId,
            reader.GetGuid(2), reader.GetInt32(3), ExecutionStateExtensions.FromStorageString(reader.GetString(4)));
    }

    /// <summary>Current execution state and optimistic version of an operation.</summary>
    public sealed record OperationState(Guid OperationId, string ExecutionState, long RowVersion, Guid IntentId, int IntentVersion);

    public async Task<OperationState?> GetOperationStateAsync(TenantContext tenant, Guid operationId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT execution_state, row_version, intent_id, intent_version FROM operation WHERE tenant_id=@t AND operation_id=@o",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("o", operationId);
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) return null;
        return new OperationState(operationId, reader.GetString(0), reader.GetInt64(1), reader.GetGuid(2), reader.GetInt32(3));
    }

    /// <summary>Reads the latest attempt for an operation.</summary>
    public async Task<Attempt?> GetLatestAttemptAsync(TenantContext tenant, Guid operationId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT attempt_no, provider_id, provider_request_ref, provider_ref, dispatch_state, fencing_token FROM attempt WHERE tenant_id=@t AND operation_id=@o ORDER BY attempt_no DESC LIMIT 1",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("o", operationId);
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) return null;
        return new Attempt(operationId, tenant.TenantId, reader.GetInt32(0), reader.GetString(1), reader.GetString(2),
            reader.IsDBNull(3) ? null : reader.GetString(3), reader.GetString(4), reader.GetInt64(5));
    }

    /// <summary>Updates an attempt's dispatch state and provider reference after the call.</summary>
    public async Task UpdateAttemptAsync(TenantContext tenant, Guid operationId, int attemptNo,
        string dispatchState, string? providerRef, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "UPDATE attempt SET dispatch_state=@d, provider_ref=@r WHERE tenant_id=@t AND operation_id=@o AND attempt_no=@n",
            connection);
        command.Parameters.AddWithValue("d", dispatchState);
        command.Parameters.AddWithValue("r", (object?)providerRef ?? DBNull.Value);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("o", operationId);
        command.Parameters.AddWithValue("n", attemptNo);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }

    private static string StateColumn(LifecycleDimension dimension) => dimension switch
    {
        LifecycleDimension.Execution => "execution_state",
        LifecycleDimension.Amount => "amount_state",
        LifecycleDimension.Settlement => "settlement_state",
        LifecycleDimension.Dispute => "dispute_state",
        _ => throw new ArgumentOutOfRangeException(nameof(dimension)),
    };

    /// <summary>
    /// Applies a legal lifecycle transition with optimistic versioning and writes the event.
    /// Throws <see cref="ConcurrencyException"/> on lost update, <see cref="InvalidOperationException"/> on illegal transition.
    /// </summary>
    public async Task<string> TransitionAsync(TenantContext tenant, Guid operationId, long expectedRowVersion,
        LifecycleDimension dimension, string fromState, string eventName,
        string? auditEventType = null, string? auditPayloadJson = null, CancellationToken cancellationToken = default)
    {
        var toState = LifecycleTables.RequireTransition(dimension, fromState, eventName);
        var column = StateColumn(dimension);

        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        // Lock the operation row and verify state + version.
        await using (var check = new NpgsqlCommand(
            $"SELECT row_version, {column} FROM operation WHERE tenant_id=@t AND operation_id=@o FOR UPDATE", connection, transaction))
        {
            check.Parameters.AddWithValue("t", tenant.TenantId);
            check.Parameters.AddWithValue("o", operationId);
            await using var reader = await check.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
                throw new ConcurrencyException("Operation not found.");
            var rowVersion = reader.GetInt64(0);
            var currentState = reader.GetString(1);
            if (rowVersion != expectedRowVersion)
                throw new ConcurrencyException($"Row version mismatch: expected {expectedRowVersion}, found {rowVersion}.");
            if (currentState != fromState)
                throw new InvalidOperationException($"State mismatch: expected {fromState}, found {currentState}.");
        }

        // Next event sequence.
        long seq;
        await using (var seqCmd = new NpgsqlCommand(
            "SELECT COALESCE(MAX(seq), 0) + 1 FROM operation_event WHERE tenant_id=@t AND operation_id=@o", connection, transaction))
        {
            seqCmd.Parameters.AddWithValue("t", tenant.TenantId);
            seqCmd.Parameters.AddWithValue("o", operationId);
            seq = (long)(await seqCmd.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false))!;
        }

        var payload = JsonSerializer.Serialize(new { dimension = dimension.ToString(), from = fromState, to = toState });
        await using (var evt = new NpgsqlCommand(
            "INSERT INTO operation_event (tenant_id, operation_id, seq, event_type, schema_version, occurred_at, redacted_payload) VALUES (@t,@o,@s,@e,1,now(),@p::jsonb)", connection, transaction))
        {
            evt.Parameters.AddWithValue("t", tenant.TenantId);
            evt.Parameters.AddWithValue("o", operationId);
            evt.Parameters.AddWithValue("s", seq);
            evt.Parameters.AddWithValue("e", eventName);
            evt.Parameters.AddWithValue("p", payload);
            await evt.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await using (var upd = new NpgsqlCommand(
            $"UPDATE operation SET {column}=@s, row_version=row_version+1 WHERE tenant_id=@t AND operation_id=@o", connection, transaction))
        {
            upd.Parameters.AddWithValue("s", toState);
            upd.Parameters.AddWithValue("t", tenant.TenantId);
            upd.Parameters.AddWithValue("o", operationId);
            await upd.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        if (auditEventType is not null)
        {
            await using var audit = new NpgsqlCommand(
                "INSERT INTO operation_event (tenant_id, operation_id, seq, event_type, schema_version, occurred_at, redacted_payload) VALUES (@t,@o,@s,@e,1,now(),@p::jsonb)", connection, transaction);
            audit.Parameters.AddWithValue("t", tenant.TenantId);
            audit.Parameters.AddWithValue("o", operationId);
            audit.Parameters.AddWithValue("s", seq + 1);
            audit.Parameters.AddWithValue("e", auditEventType);
            audit.Parameters.AddWithValue("p", auditPayloadJson ?? "{}");
            await audit.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        // Outbox row in the same transaction as the state change (PV-09).
        await using (var outbox = new NpgsqlCommand(
            "INSERT INTO outbox (tenant_id, operation_id, seq) VALUES (@t,@o,@s) ON CONFLICT DO NOTHING", connection, transaction))
        {
            outbox.Parameters.AddWithValue("t", tenant.TenantId);
            outbox.Parameters.AddWithValue("o", operationId);
            outbox.Parameters.AddWithValue("s", seq);
            await outbox.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return toState;
    }

    /// <summary>Quarantines an operation (e.g. unmapped provider status). Bypasses the transition table by design.</summary>
    public async Task QuarantineAsync(TenantContext tenant, Guid operationId, long expectedRowVersion, string reason, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        await using (var check = new NpgsqlCommand(
            "SELECT row_version, execution_state FROM operation WHERE tenant_id=@t AND operation_id=@o FOR UPDATE", connection, transaction))
        {
            check.Parameters.AddWithValue("t", tenant.TenantId);
            check.Parameters.AddWithValue("o", operationId);
            await using var reader = await check.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
                throw new ConcurrencyException("Operation not found.");
            if (reader.GetInt64(0) != expectedRowVersion)
                throw new ConcurrencyException($"Row version mismatch: expected {expectedRowVersion}, found {reader.GetInt64(0)}.");
        }

        long seq;
        await using (var seqCmd = new NpgsqlCommand(
            "SELECT COALESCE(MAX(seq), 0) + 1 FROM operation_event WHERE tenant_id=@t AND operation_id=@o", connection, transaction))
        {
            seqCmd.Parameters.AddWithValue("t", tenant.TenantId);
            seqCmd.Parameters.AddWithValue("o", operationId);
            seq = (long)(await seqCmd.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false))!;
        }

        var payload = JsonSerializer.Serialize(new { reason });
        await using (var evt = new NpgsqlCommand(
            "INSERT INTO operation_event (tenant_id, operation_id, seq, event_type, schema_version, occurred_at, redacted_payload) VALUES (@t,@o,@s,'quarantine',1,now(),@p::jsonb)", connection, transaction))
        {
            evt.Parameters.AddWithValue("t", tenant.TenantId);
            evt.Parameters.AddWithValue("o", operationId);
            evt.Parameters.AddWithValue("s", seq);
            evt.Parameters.AddWithValue("p", payload);
            await evt.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await using (var upd = new NpgsqlCommand(
            "UPDATE operation SET execution_state='QUARANTINED', row_version=row_version+1 WHERE tenant_id=@t AND operation_id=@o", connection, transaction))
        {
            upd.Parameters.AddWithValue("t", tenant.TenantId);
            upd.Parameters.AddWithValue("o", operationId);
            await upd.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
    }
}
