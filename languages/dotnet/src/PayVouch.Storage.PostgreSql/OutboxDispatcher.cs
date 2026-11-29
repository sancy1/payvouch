using System.Globalization;
using Npgsql;

namespace PayVouch.Storage.PostgreSql;

/// <summary>One outbox event delivered to the application handler.</summary>
public sealed record OutboxEvent(Guid TenantId, Guid OperationId, long Seq, string EventType, string PayloadJson);

/// <summary>Application handler for outbox events. Must be idempotent (duplicates have no second effect).</summary>
public interface IOutboxHandler
{
    Task HandleAsync(OutboxEvent evt, CancellationToken cancellationToken = default);
}

/// <summary>
/// Polling dispatcher: delivers committed outbox events to the application handler and marks
/// them dispatched only after the handler succeeds. No broker dependency. Crash between commit
/// and handler still delivers once the process returns.
/// </summary>
public sealed class OutboxDispatcher
{
    private readonly string _connectionString;

    public OutboxDispatcher(string connectionString) => _connectionString = connectionString;

    /// <summary>Delivers all pending outbox events. Returns the number delivered.</summary>
    public async Task<int> DispatchPendingAsync(IOutboxHandler handler, int limit = 100, Guid? tenantId = null, CancellationToken cancellationToken = default)
    {
        var pending = new List<OutboxEvent>();
        await using (var connection = new NpgsqlConnection(_connectionString))
        {
            await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
            var sql = """
                SELECT o.tenant_id, o.operation_id, o.seq, e.event_type, e.redacted_payload::text
                FROM outbox o JOIN operation_event e ON e.tenant_id=o.tenant_id AND e.operation_id=o.operation_id AND e.seq=o.seq
                WHERE o.dispatched_at IS NULL
                """;
            if (tenantId is not null) sql += " AND o.tenant_id=@t";
            sql += " ORDER BY o.seq LIMIT @l";
            await using var command = new NpgsqlCommand(sql, connection);
            if (tenantId is not null) command.Parameters.AddWithValue("t", tenantId.Value);
            command.Parameters.AddWithValue("l", limit);
            await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
                pending.Add(new OutboxEvent(reader.GetGuid(0), reader.GetGuid(1), reader.GetInt64(2), reader.GetString(3), reader.GetString(4)));
        }

        var delivered = 0;
        foreach (var evt in pending)
        {
            await handler.HandleAsync(evt, cancellationToken).ConfigureAwait(false); // throws -> stays pending
            await MarkDispatchedAsync(evt, cancellationToken).ConfigureAwait(false);
            delivered++;
        }
        return delivered;
    }

    private async Task MarkDispatchedAsync(OutboxEvent evt, CancellationToken cancellationToken)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "UPDATE outbox SET dispatched_at=now() WHERE tenant_id=@t AND operation_id=@o AND seq=@s", connection);
        command.Parameters.AddWithValue("t", evt.TenantId);
        command.Parameters.AddWithValue("o", evt.OperationId);
        command.Parameters.AddWithValue("s", evt.Seq);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }
}

/// <summary>Operational signals in payment language. No personal data in telemetry.</summary>
public sealed record OperationalSignals(TimeSpan? OldestUnknownAge, long DuplicateWebhookCount, TimeSpan? WebhookLag);

public sealed class OperationalSignalSource
{
    private readonly string _connectionString;

    public OperationalSignalSource(string connectionString) => _connectionString = connectionString;

    public async Task<OperationalSignals> GetAsync(CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);

        TimeSpan? oldestUnknown = null;
        await using (var cmd = new NpgsqlCommand(
            "SELECT EXTRACT(EPOCH FROM (now() - MIN(created_at))) FROM operation WHERE execution_state='UNKNOWN'", connection))
        {
            var result = await cmd.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false);
            if (result is not null and not DBNull) oldestUnknown = TimeSpan.FromSeconds(Convert.ToDouble(result, CultureInfo.InvariantCulture));
        }

        long duplicates = 0;
        await using (var cmd = new NpgsqlCommand("SELECT COALESCE(SUM(duplicate_count), 0) FROM webhook_inbox", connection))
            duplicates = (long)(await cmd.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false))!;

        TimeSpan? webhookLag = null;
        await using (var cmd = new NpgsqlCommand(
            "SELECT EXTRACT(EPOCH FROM (now() - MIN(received_at))) FROM webhook_inbox WHERE status IN ('RECEIVED','CONFIRMING')", connection))
        {
            var result = await cmd.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false);
            if (result is not null and not DBNull) webhookLag = TimeSpan.FromSeconds(Convert.ToDouble(result, CultureInfo.InvariantCulture));
        }

        return new OperationalSignals(oldestUnknown, duplicates, webhookLag);
    }
}
