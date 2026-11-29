using Npgsql;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>A message published to a broker. OrderingKey is the per-operation ordering key.</summary>
public sealed record OutboxMessage(Guid TenantId, Guid OperationId, long Seq, string EventType, string PayloadJson, string OrderingKey);

/// <summary>
/// Broker relay interface. Delivery is at-least-once: a relay may deliver a message more
/// than once; consumers must deduplicate (inbox). Implementations must not throw for
/// duplicate delivery; they throw only when the broker is unreachable.
/// </summary>
public interface IOutboxRelay
{
    Task PublishAsync(OutboxMessage message, CancellationToken cancellationToken = default);
}

/// <summary>
/// Relay dispatcher: publishes committed outbox events to a broker via IOutboxRelay.
/// Per-operation ordering: events are published in (operation_id, seq) order and a failed
/// publish stops the batch (no skipping ahead). Broker outage loses nothing: unpublished
/// events stay pending and are retried; relay restart re-reads from the outbox.
/// Events that exceed maxAttempts are moved to the dead-letter table.
/// </summary>
public sealed class OutboxRelayDispatcher
{
    private readonly string _connectionString;

    public OutboxRelayDispatcher(string connectionString) => _connectionString = connectionString;

    public async Task<int> DispatchPendingAsync(IOutboxRelay relay, int limit = 100, int maxAttempts = 10, Guid? tenantId = null, CancellationToken cancellationToken = default)
    {
        var pending = new List<(OutboxMessage Message, int Attempts)>();
        await using (var connection = new NpgsqlConnection(_connectionString))
        {
            await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
            var sql = """
                SELECT o.tenant_id, o.operation_id, o.seq, e.event_type, e.redacted_payload::text, o.publish_attempts
                FROM outbox o JOIN operation_event e ON e.tenant_id=o.tenant_id AND e.operation_id=o.operation_id AND e.seq=o.seq
                WHERE o.dispatched_at IS NULL
                """;
            if (tenantId is not null) sql += " AND o.tenant_id=@t";
            sql += " ORDER BY o.operation_id, o.seq LIMIT @l";
            await using var command = new NpgsqlCommand(sql, connection);
            if (tenantId is not null) command.Parameters.AddWithValue("t", tenantId.Value);
            command.Parameters.AddWithValue("l", limit);
            await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
            {
                var tid = reader.GetGuid(0);
                var operationId = reader.GetGuid(1);
                var seq = reader.GetInt64(2);
                pending.Add((new OutboxMessage(tid, operationId, seq, reader.GetString(3), reader.GetString(4), operationId.ToString("D")), reader.GetInt32(5)));
            }
        }

        var published = 0;
        foreach (var (message, attempts) in pending)
        {
            try
            {
                await relay.PublishAsync(message, cancellationToken).ConfigureAwait(false);
                await MarkDispatchedAsync(message, cancellationToken).ConfigureAwait(false);
                published++;
            }
            catch (Exception ex) when (ex is not OperationCanceledException)
            {
                await RecordFailureAsync(message, attempts + 1, ex.Message, maxAttempts, cancellationToken).ConfigureAwait(false);
                break; // stop the batch: preserve per-operation ordering, retry later
            }
        }
        return published;
    }

    private async Task MarkDispatchedAsync(OutboxMessage message, CancellationToken cancellationToken)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "UPDATE outbox SET dispatched_at=now() WHERE tenant_id=@t AND operation_id=@o AND seq=@s", connection);
        command.Parameters.AddWithValue("t", message.TenantId);
        command.Parameters.AddWithValue("o", message.OperationId);
        command.Parameters.AddWithValue("s", message.Seq);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }

    private async Task RecordFailureAsync(OutboxMessage message, int attempts, string error, int maxAttempts, CancellationToken cancellationToken)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);
        if (attempts >= maxAttempts)
        {
            await using (var dead = new NpgsqlCommand(
                """
                INSERT INTO outbox_dead_letter (tenant_id, operation_id, seq, event_type, payload, attempts, last_error)
                SELECT o.tenant_id, o.operation_id, o.seq, e.event_type, e.redacted_payload::text, @a, @err
                FROM outbox o JOIN operation_event e ON e.tenant_id=o.tenant_id AND e.operation_id=o.operation_id AND e.seq=o.seq
                WHERE o.tenant_id=@t AND o.operation_id=@o AND o.seq=@s
                ON CONFLICT DO NOTHING
                """, connection, transaction))
            {
                dead.Parameters.AddWithValue("t", message.TenantId);
                dead.Parameters.AddWithValue("o", message.OperationId);
                dead.Parameters.AddWithValue("s", message.Seq);
                dead.Parameters.AddWithValue("a", attempts);
                dead.Parameters.AddWithValue("err", error);
                await dead.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
            }
            await using (var remove = new NpgsqlCommand(
                "DELETE FROM outbox WHERE tenant_id=@t AND operation_id=@o AND seq=@s", connection, transaction))
            {
                remove.Parameters.AddWithValue("t", message.TenantId);
                remove.Parameters.AddWithValue("o", message.OperationId);
                remove.Parameters.AddWithValue("s", message.Seq);
                await remove.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
            }
        }
        else
        {
            await using var update = new NpgsqlCommand(
                "UPDATE outbox SET publish_attempts=@a, last_error=@err WHERE tenant_id=@t AND operation_id=@o AND seq=@s",
                connection, transaction);
            update.Parameters.AddWithValue("a", attempts);
            update.Parameters.AddWithValue("err", error);
            update.Parameters.AddWithValue("t", message.TenantId);
            update.Parameters.AddWithValue("o", message.OperationId);
            update.Parameters.AddWithValue("s", message.Seq);
            await update.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }
        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
    }
}

/// <summary>
/// Inbox deduplication: records an incoming message key once; duplicates return false
/// and have no second effect (PV-09).
/// </summary>
public sealed class InboxStore
{
    private readonly string _connectionString;

    public InboxStore(string connectionString) => _connectionString = connectionString;

    /// <summary>Returns true if this is the first time the message key is seen.</summary>
    public async Task<bool> TryRecordAsync(TenantContext tenant, string consumer, string messageKey, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "INSERT INTO inbox_message (tenant_id, consumer, message_key) VALUES (@t, @c, @k) ON CONFLICT DO NOTHING",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("c", consumer);
        command.Parameters.AddWithValue("k", messageKey);
        return await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false) == 1;
    }

    public async Task MarkProcessedAsync(TenantContext tenant, string consumer, string messageKey, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "UPDATE inbox_message SET processed_at=now() WHERE tenant_id=@t AND consumer=@c AND message_key=@k",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("c", consumer);
        command.Parameters.AddWithValue("k", messageKey);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }
}

/// <summary>Retention: removes dispatched outbox rows older than the retention period.</summary>
public sealed class OutboxRetention
{
    private readonly string _connectionString;

    public OutboxRetention(string connectionString) => _connectionString = connectionString;

    public async Task<int> PurgeDispatchedAsync(TimeSpan olderThan, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "DELETE FROM outbox WHERE dispatched_at IS NOT NULL AND dispatched_at < now() - make_interval(secs => @s)", connection);
        command.Parameters.AddWithValue("s", olderThan.TotalSeconds);
        return await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }
}
