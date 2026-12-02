using Npgsql;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>A stored case with its append-only event timeline.</summary>
public sealed record StoredCase(Guid CaseId, Guid TenantId, Guid? OperationId, string CaseType,
    string Status, DateTimeOffset? Deadline, DateTimeOffset OpenedAt);

public sealed record CaseEvent(long Seq, string EventType, string Detail, DateTimeOffset OccurredAt);

/// <summary>
/// Durable case store (PV-44). Cases and their timelines are append-only;
/// closing a case writes a CLOSE event rather than mutating history.
/// </summary>
public sealed class CaseStore
{
    private readonly string _connectionString;

    public CaseStore(string connectionString) => _connectionString = connectionString;

    /// <summary>Opens a case and records the OPEN event atomically.</summary>
    public async Task<Guid> OpenAsync(TenantContext tenant, Guid? operationId, string caseType,
        TimeSpan deadline, DateTimeOffset now, CancellationToken cancellationToken = default)
    {
        var caseId = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        await using (var cmd = new NpgsqlCommand(
            "INSERT INTO payment_case (tenant_id, case_id, operation_id, case_type, status, deadline, opened_at) VALUES (@t, @c, @o, @ty, 'OPEN', @dl, @now)",
            connection, transaction))
        {
            cmd.Parameters.AddWithValue("t", tenant.TenantId);
            cmd.Parameters.AddWithValue("c", caseId);
            cmd.Parameters.AddWithValue("o", (object?)operationId ?? DBNull.Value);
            cmd.Parameters.AddWithValue("ty", caseType);
            cmd.Parameters.AddWithValue("dl", now + deadline);
            cmd.Parameters.AddWithValue("now", now);
            await cmd.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await InsertEventAsync(connection, transaction, tenant.TenantId, caseId, "OPEN", "", now, cancellationToken);
        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return caseId;
    }

    /// <summary>Appends an event to a case timeline.</summary>
    public async Task AppendEventAsync(TenantContext tenant, Guid caseId, string eventType, string detail,
        CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);
        await InsertEventAsync(connection, transaction, tenant.TenantId, caseId, eventType, detail,
            DateTimeOffset.UtcNow, cancellationToken);
        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
    }

    /// <summary>Closes a case: writes CLOSE event and marks status (status column is the only mutable field).</summary>
    public async Task<bool> CloseAsync(TenantContext tenant, Guid caseId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        int updated;
        await using (var cmd = new NpgsqlCommand(
            "UPDATE payment_case SET status='CLOSED', closed_at=now() WHERE tenant_id=@t AND case_id=@c AND status='OPEN'",
            connection, transaction))
        {
            cmd.Parameters.AddWithValue("t", tenant.TenantId);
            cmd.Parameters.AddWithValue("c", caseId);
            updated = await cmd.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }
        if (updated == 0) { await transaction.RollbackAsync(cancellationToken).ConfigureAwait(false); return false; }

        await InsertEventAsync(connection, transaction, tenant.TenantId, caseId, "CLOSE", "", DateTimeOffset.UtcNow, cancellationToken);
        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return true;
    }

    public async Task<StoredCase?> GetAsync(TenantContext tenant, Guid caseId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var cmd = new NpgsqlCommand(
            "SELECT case_id, operation_id, case_type, status, deadline, opened_at FROM payment_case WHERE tenant_id=@t AND case_id=@c",
            connection);
        cmd.Parameters.AddWithValue("t", tenant.TenantId);
        cmd.Parameters.AddWithValue("c", caseId);
        await using var reader = await cmd.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) return null;
        return new StoredCase(reader.GetGuid(0), tenant.TenantId,
            reader.IsDBNull(1) ? null : reader.GetGuid(1), reader.GetString(2), reader.GetString(3),
            reader.IsDBNull(4) ? null : reader.GetFieldValue<DateTimeOffset>(4), reader.GetFieldValue<DateTimeOffset>(5));
    }

    public async Task<IReadOnlyList<CaseEvent>> GetEventsAsync(TenantContext tenant, Guid caseId, CancellationToken cancellationToken = default)
    {
        var events = new List<CaseEvent>();
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var cmd = new NpgsqlCommand(
            "SELECT seq, event_type, detail, occurred_at FROM payment_case_event WHERE tenant_id=@t AND case_id=@c ORDER BY seq",
            connection);
        cmd.Parameters.AddWithValue("t", tenant.TenantId);
        cmd.Parameters.AddWithValue("c", caseId);
        await using var reader = await cmd.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
            events.Add(new CaseEvent(reader.GetInt64(0), reader.GetString(1), reader.GetString(2), reader.GetFieldValue<DateTimeOffset>(3)));
        return events;
    }

    private static async Task InsertEventAsync(NpgsqlConnection connection, NpgsqlTransaction transaction,
        Guid tenantId, Guid caseId, string eventType, string detail, DateTimeOffset at, CancellationToken cancellationToken)
    {
        await using var cmd = new NpgsqlCommand(
            "INSERT INTO payment_case_event (tenant_id, case_id, seq, event_type, detail, occurred_at) " +
            "SELECT @t, @c, COALESCE(MAX(seq),0)+1, @et, @d, @at FROM payment_case_event WHERE tenant_id=@t AND case_id=@c",
            connection, transaction);
        cmd.Parameters.AddWithValue("t", tenantId);
        cmd.Parameters.AddWithValue("c", caseId);
        cmd.Parameters.AddWithValue("et", eventType);
        cmd.Parameters.AddWithValue("d", detail);
        cmd.Parameters.AddWithValue("at", at);
        await cmd.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }
}
