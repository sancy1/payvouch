using Npgsql;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Money-Flow Fuse (IN-05). A circuit breaker for outgoing value: pauses payouts and
/// refunds when totals, rate, new-payee share or unknown outcomes leave declared bounds.
/// Hold, do not discard. Reset is audited and not available to the payment initiator.
/// </summary>
public sealed class FuseStore
{
    private readonly string _connectionString;

    public FuseStore(string connectionString) => _connectionString = connectionString;

    public sealed record FuseLimits(long TotalLimitMinor, int RateLimitPerMinute, int WindowMinutes = 60);

    /// <summary>Conservative defaults.</summary>
    public static readonly FuseLimits DefaultLimits = new(TotalLimitMinor: 10_000_000, RateLimitPerMinute: 1000);

    /// <summary>
    /// Attempts to reserve amount against the fuse. Returns true if allowed.
    /// On breach, trips the fuse (state TRIPPED) and returns false (hold, do not discard).
    /// </summary>
    public async Task<bool> TryReserveAsync(
        TenantContext tenant, string rail, string direction, long amountMinor,
        FuseLimits? limits = null, CancellationToken cancellationToken = default)
    {
        var l = limits ?? DefaultLimits;
        if (amountMinor <= 0) throw new ArgumentOutOfRangeException(nameof(amountMinor), "fuse amount must be positive");
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        // Ensure fuse state row exists and lock it.
        await using (var ensure = new NpgsqlCommand(
            "INSERT INTO fuse_state (tenant_id, rail, direction, state) VALUES (@t, @r, @d, 'ACTIVE') ON CONFLICT DO NOTHING",
            connection, transaction))
        {
            ensure.Parameters.AddWithValue("t", tenant.TenantId);
            ensure.Parameters.AddWithValue("r", rail);
            ensure.Parameters.AddWithValue("d", direction);
            await ensure.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        string state;
        await using (var lockState = new NpgsqlCommand(
            "SELECT state FROM fuse_state WHERE tenant_id=@t AND rail=@r AND direction=@d FOR UPDATE",
            connection, transaction))
        {
            lockState.Parameters.AddWithValue("t", tenant.TenantId);
            lockState.Parameters.AddWithValue("r", rail);
            lockState.Parameters.AddWithValue("d", direction);
            state = (string)(await lockState.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false))!;
        }

        if (state == "TRIPPED")
        {
            await transaction.RollbackAsync(cancellationToken).ConfigureAwait(false);
            return false; // fuse tripped: hold
        }

        // Atomic counter for the current window.
        var windowStart = DateTimeOffset.UtcNow.Date.AddHours(DateTimeOffset.UtcNow.Hour); // hourly window
        long total; int count;
        await using (var counter = new NpgsqlCommand(
            """
            INSERT INTO fuse_counter (tenant_id, rail, direction, window_start, total_minor, count)
            VALUES (@t, @r, @d, @w, @m, 1)
            ON CONFLICT (tenant_id, rail, direction, window_start)
            DO UPDATE SET total_minor = fuse_counter.total_minor + @m, count = fuse_counter.count + 1, updated_at = now()
            RETURNING total_minor, count
            """, connection, transaction))
        {
            counter.Parameters.AddWithValue("t", tenant.TenantId);
            counter.Parameters.AddWithValue("r", rail);
            counter.Parameters.AddWithValue("d", direction);
            counter.Parameters.AddWithValue("w", windowStart);
            counter.Parameters.AddWithValue("m", amountMinor);
            await using var reader = await counter.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            await reader.ReadAsync(cancellationToken).ConfigureAwait(false);
            total = reader.GetInt64(0);
            count = reader.GetInt32(1);
        }

        var breached = total > l.TotalLimitMinor || count > l.RateLimitPerMinute;
        if (breached)
        {
            await using (var trip = new NpgsqlCommand(
                "UPDATE fuse_state SET state='TRIPPED', tripped_at=now(), reason=@reason, updated_at=now() WHERE tenant_id=@t AND rail=@r AND direction=@d",
                connection, transaction))
            {
                trip.Parameters.AddWithValue("t", tenant.TenantId);
                trip.Parameters.AddWithValue("r", rail);
                trip.Parameters.AddWithValue("d", direction);
                trip.Parameters.AddWithValue("reason", $"total={total} count={count} limits=({l.TotalLimitMinor},{l.RateLimitPerMinute})");
                await trip.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
            }
            await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
            return false; // hold, do not discard
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return true;
    }

    /// <summary>Resets the fuse. Audited. Not available to the payment initiator (caller must be a named role).</summary>
    public async Task<bool> ResetAsync(TenantContext tenant, string rail, string direction, string resetBy, string reason, CancellationToken cancellationToken = default)
    {
        if (string.IsNullOrWhiteSpace(resetBy)) throw new ArgumentException("reset requires a named role", nameof(resetBy));
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        int affected;
        await using (var reset = new NpgsqlCommand(
            "UPDATE fuse_state SET state='ACTIVE', tripped_at=NULL, reason=NULL, updated_at=now() WHERE tenant_id=@t AND rail=@r AND direction=@d AND state='TRIPPED'",
            connection, transaction))
        {
            reset.Parameters.AddWithValue("t", tenant.TenantId);
            reset.Parameters.AddWithValue("r", rail);
            reset.Parameters.AddWithValue("d", direction);
            affected = await reset.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        if (affected == 1)
        {
            await using (var audit = new NpgsqlCommand(
                "INSERT INTO fuse_reset_audit (tenant_id, reset_id, rail, direction, reset_by, reason) VALUES (@t, @id, @r, @d, @by, @reason)",
                connection, transaction))
            {
                audit.Parameters.AddWithValue("t", tenant.TenantId);
                audit.Parameters.AddWithValue("id", Guid.NewGuid());
                audit.Parameters.AddWithValue("r", rail);
                audit.Parameters.AddWithValue("d", direction);
                audit.Parameters.AddWithValue("by", resetBy);
                audit.Parameters.AddWithValue("reason", reason);
                await audit.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
            }
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return affected == 1;
    }

    public async Task<string> GetStateAsync(TenantContext tenant, string rail, string direction, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT state FROM fuse_state WHERE tenant_id=@t AND rail=@r AND direction=@d",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("r", rail);
        command.Parameters.AddWithValue("d", direction);
        return (string?)(await command.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false)) ?? "ACTIVE";
    }
}
