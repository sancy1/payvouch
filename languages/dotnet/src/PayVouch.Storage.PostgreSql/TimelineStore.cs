using Npgsql;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>Timeline query: one query shows a payment's timeline (PV-45).</summary>
public sealed class TimelineStore
{
    private readonly string _connectionString;

    public TimelineStore(string connectionString) => _connectionString = connectionString;

    public sealed record TimelineEvent(DateTimeOffset At, string Source, string EventType, string Summary);

    public async Task<IReadOnlyList<TimelineEvent>> GetTimelineAsync(TenantContext tenant, Guid operationId, CancellationToken cancellationToken = default)
    {
        var events = new List<TimelineEvent>();
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);

        // Operation state transitions (operation_event).
        await using (var cmd = new NpgsqlCommand(
            "SELECT occurred_at, 'operation_event' AS source, event_type AS event_type, '' AS summary FROM operation_event WHERE tenant_id=@t AND operation_id=@o ORDER BY seq",
            connection))
        {
            cmd.Parameters.AddWithValue("t", tenant.TenantId);
            cmd.Parameters.AddWithValue("o", operationId);
            await using var reader = await cmd.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
                events.Add(new TimelineEvent(reader.GetFieldValue<DateTimeOffset>(0), reader.GetString(1), reader.GetString(2), reader.GetString(3)));
        }

        // Attempts.
        await using (var cmd = new NpgsqlCommand(
            "SELECT created_at, 'attempt' AS source, dispatch_state AS event_type, provider_id AS summary FROM attempt WHERE tenant_id=@t AND operation_id=@o ORDER BY attempt_no",
            connection))
        {
            cmd.Parameters.AddWithValue("t", tenant.TenantId);
            cmd.Parameters.AddWithValue("o", operationId);
            await using var reader = await cmd.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
                events.Add(new TimelineEvent(reader.GetFieldValue<DateTimeOffset>(0), reader.GetString(1), reader.GetString(2), reader.GetString(3)));
        }

        // Evidence entries.
        await using (var cmd = new NpgsqlCommand(
            "SELECT occurred_at, 'evidence' AS source, event_type AS event_type, redacted_payload AS summary FROM evidence_entry WHERE tenant_id=@t AND redacted_payload LIKE @p ORDER BY seq",
            connection))
        {
            cmd.Parameters.AddWithValue("t", tenant.TenantId);
            cmd.Parameters.AddWithValue("p", $"%{operationId}%");
            await using var reader = await cmd.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
                events.Add(new TimelineEvent(reader.GetFieldValue<DateTimeOffset>(0), reader.GetString(1), reader.GetString(2), reader.GetString(3)));
        }

        return events.OrderBy(e => e.At).ToList();
    }
}
