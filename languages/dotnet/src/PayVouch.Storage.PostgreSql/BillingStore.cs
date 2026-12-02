using Npgsql;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>A stored recurring billing schedule (PV-53).</summary>
public sealed record StoredBillingSchedule(Guid ScheduleId, Guid TenantId, string CustomerRef, string PayeeRef,
    long AmountMinor, string Currency, string Frequency, DateOnly StartDate, string? ConsentRef, string Status);

/// <summary>
/// Durable billing schedule store (PV-53). Schedules carry the consent reference
/// required before merchant-initiated charges.
/// </summary>
public sealed class BillingStore
{
    private readonly string _connectionString;

    public BillingStore(string connectionString) => _connectionString = connectionString;

    public async Task<Guid> CreateAsync(TenantContext tenant, string customerRef, string payeeRef,
        long amountMinor, string currency, string frequency, DateOnly startDate, string? consentRef,
        CancellationToken cancellationToken = default)
    {
        if (amountMinor <= 0) throw new ArgumentOutOfRangeException(nameof(amountMinor), "amount must be positive");
        var scheduleId = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var cmd = new NpgsqlCommand(
            "INSERT INTO billing_schedule (tenant_id, schedule_id, customer_ref, payee_ref, amount_minor, currency, frequency, start_date, consent_ref, status) " +
            "VALUES (@t, @s, @cu, @p, @m, @c, @f, @sd, @cr, 'ACTIVE')",
            connection);
        cmd.Parameters.AddWithValue("t", tenant.TenantId);
        cmd.Parameters.AddWithValue("s", scheduleId);
        cmd.Parameters.AddWithValue("cu", customerRef);
        cmd.Parameters.AddWithValue("p", payeeRef);
        cmd.Parameters.AddWithValue("m", amountMinor);
        cmd.Parameters.AddWithValue("c", currency);
        cmd.Parameters.AddWithValue("f", frequency);
        cmd.Parameters.AddWithValue("sd", startDate);
        cmd.Parameters.AddWithValue("cr", (object?)consentRef ?? DBNull.Value);
        await cmd.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        return scheduleId;
    }

    public async Task<StoredBillingSchedule?> GetAsync(TenantContext tenant, Guid scheduleId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var cmd = new NpgsqlCommand(
            "SELECT schedule_id, customer_ref, payee_ref, amount_minor, currency, frequency, start_date, consent_ref, status FROM billing_schedule WHERE tenant_id=@t AND schedule_id=@s",
            connection);
        cmd.Parameters.AddWithValue("t", tenant.TenantId);
        cmd.Parameters.AddWithValue("s", scheduleId);
        await using var reader = await cmd.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) return null;
        return new StoredBillingSchedule(reader.GetGuid(0), tenant.TenantId, reader.GetString(1), reader.GetString(2),
            reader.GetInt64(3), reader.GetString(4), reader.GetString(5), reader.GetFieldValue<DateOnly>(6),
            reader.IsDBNull(7) ? null : reader.GetString(7), reader.GetString(8));
    }

    public async Task<IReadOnlyList<StoredBillingSchedule>> ListAsync(TenantContext tenant, CancellationToken cancellationToken = default)
    {
        var list = new List<StoredBillingSchedule>();
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var cmd = new NpgsqlCommand(
            "SELECT schedule_id, customer_ref, payee_ref, amount_minor, currency, frequency, start_date, consent_ref, status FROM billing_schedule WHERE tenant_id=@t ORDER BY created_at",
            connection);
        cmd.Parameters.AddWithValue("t", tenant.TenantId);
        await using var reader = await cmd.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        while (await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
            list.Add(new StoredBillingSchedule(reader.GetGuid(0), tenant.TenantId, reader.GetString(1), reader.GetString(2),
                reader.GetInt64(3), reader.GetString(4), reader.GetString(5), reader.GetFieldValue<DateOnly>(6),
                reader.IsDBNull(7) ? null : reader.GetString(7), reader.GetString(8)));
        return list;
    }

    /// <summary>Suspends or cancels a schedule.</summary>
    public async Task<bool> SetStatusAsync(TenantContext tenant, Guid scheduleId, string status, CancellationToken cancellationToken = default)
    {
        if (status is not ("ACTIVE" or "SUSPENDED" or "CANCELLED")) throw new ArgumentException("invalid status", nameof(status));
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var cmd = new NpgsqlCommand(
            "UPDATE billing_schedule SET status=@s WHERE tenant_id=@t AND schedule_id=@i", connection);
        cmd.Parameters.AddWithValue("s", status);
        cmd.Parameters.AddWithValue("t", tenant.TenantId);
        cmd.Parameters.AddWithValue("i", scheduleId);
        return await cmd.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false) == 1;
    }
}
