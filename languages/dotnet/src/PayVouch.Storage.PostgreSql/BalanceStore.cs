using Npgsql;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

public sealed record BalanceProjection(long Settled, long Pending, long Reserved)
{
    public long Available => Settled - Pending - Reserved;
}

public sealed record Hold(Guid HoldId, Guid TenantId, Guid AccountId, Guid? OperationId, long AmountMinor, string Currency, string State, DateTimeOffset ExpiresAt);

/// <summary>
/// Balances, holds and double-spend protection (PV-15, PV-07). Holds reserve funds
/// atomically with row locks; concurrent withdrawals never overdraw. Unknown keeps
/// its hold: release is refused while the linked operation is UNKNOWN.
/// </summary>
public sealed class BalanceStore
{
    private readonly string _connectionString;

    public BalanceStore(string connectionString) => _connectionString = connectionString;

    public async Task<BalanceProjection> GetAsync(TenantContext tenant, Guid accountId, string currency, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT settled, pending, reserved FROM balance_projection WHERE tenant_id=@t AND account_id=@a AND currency=@c",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("a", accountId);
        command.Parameters.AddWithValue("c", currency);
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) return new BalanceProjection(0, 0, 0);
        return new BalanceProjection(reader.GetInt64(0), reader.GetInt64(1), reader.GetInt64(2));
    }

    /// <summary>Rebuilds the projection from the ledger (settled) and active holds (reserved).</summary>
    public async Task RebuildAsync(TenantContext tenant, Guid accountId, string currency, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        long settled;
        await using (var s = new NpgsqlCommand(
            "SELECT COALESCE(SUM(amount_minor),0) FROM ledger_line WHERE tenant_id=@t AND account_id=@a AND currency=@c",
            connection, transaction))
        {
            s.Parameters.AddWithValue("t", tenant.TenantId);
            s.Parameters.AddWithValue("a", accountId);
            s.Parameters.AddWithValue("c", currency);
            settled = Convert.ToInt64(await s.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false), System.Globalization.CultureInfo.InvariantCulture);
        }

        long reserved;
        await using (var r = new NpgsqlCommand(
            "SELECT COALESCE(SUM(amount_minor),0) FROM hold WHERE tenant_id=@t AND account_id=@a AND currency=@c AND state='ACTIVE' AND expires_at > now()",
            connection, transaction))
        {
            r.Parameters.AddWithValue("t", tenant.TenantId);
            r.Parameters.AddWithValue("a", accountId);
            r.Parameters.AddWithValue("c", currency);
            reserved = Convert.ToInt64(await r.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false), System.Globalization.CultureInfo.InvariantCulture);
        }

        await using (var upsert = new NpgsqlCommand(
            """
            INSERT INTO balance_projection (tenant_id, account_id, currency, settled, pending, reserved)
            VALUES (@t, @a, @c, @s, 0, @r)
            ON CONFLICT (tenant_id, account_id, currency) DO UPDATE SET settled=@s, reserved=@r, updated_at=now()
            """, connection, transaction))
        {
            upsert.Parameters.AddWithValue("t", tenant.TenantId);
            upsert.Parameters.AddWithValue("a", accountId);
            upsert.Parameters.AddWithValue("c", currency);
            upsert.Parameters.AddWithValue("s", settled);
            upsert.Parameters.AddWithValue("r", reserved);
            await upsert.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }
        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
    }

    /// <summary>
    /// Places a hold: reserves amount if available >= amount. Row lock on the projection
    /// serializes concurrent holds. Returns the hold id, or null if insufficient funds.
    /// </summary>
    public async Task<Guid?> HoldAsync(TenantContext tenant, Guid accountId, long amountMinor, string currency, Guid? operationId, TimeSpan ttl, CancellationToken cancellationToken = default)
    {
        if (amountMinor <= 0) throw new ArgumentOutOfRangeException(nameof(amountMinor), "hold amount must be positive");
        var holdId = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        // Ensure projection row exists, then lock it.
        await using (var ensure = new NpgsqlCommand(
            "INSERT INTO balance_projection (tenant_id, account_id, currency) VALUES (@t, @a, @c) ON CONFLICT DO NOTHING",
            connection, transaction))
        {
            ensure.Parameters.AddWithValue("t", tenant.TenantId);
            ensure.Parameters.AddWithValue("a", accountId);
            ensure.Parameters.AddWithValue("c", currency);
            await ensure.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        long settled, pending, reserved;
        await using (var lockRow = new NpgsqlCommand(
            "SELECT settled, pending, reserved FROM balance_projection WHERE tenant_id=@t AND account_id=@a AND currency=@c FOR UPDATE",
            connection, transaction))
        {
            lockRow.Parameters.AddWithValue("t", tenant.TenantId);
            lockRow.Parameters.AddWithValue("a", accountId);
            lockRow.Parameters.AddWithValue("c", currency);
            await using var reader = await lockRow.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            await reader.ReadAsync(cancellationToken).ConfigureAwait(false);
            settled = reader.GetInt64(0);
            pending = reader.GetInt64(1);
            reserved = reader.GetInt64(2);
        }

        if (settled - pending - reserved < amountMinor)
        {
            await transaction.RollbackAsync(cancellationToken).ConfigureAwait(false);
            return null;
        }

        await using (var update = new NpgsqlCommand(
            "UPDATE balance_projection SET reserved = reserved + @m, updated_at=now() WHERE tenant_id=@t AND account_id=@a AND currency=@c",
            connection, transaction))
        {
            update.Parameters.AddWithValue("m", amountMinor);
            update.Parameters.AddWithValue("t", tenant.TenantId);
            update.Parameters.AddWithValue("a", accountId);
            update.Parameters.AddWithValue("c", currency);
            await update.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await using (var insert = new NpgsqlCommand(
            "INSERT INTO hold (tenant_id, hold_id, account_id, operation_id, amount_minor, currency, state, expires_at) VALUES (@t, @h, @a, @o, @m, @c, 'ACTIVE', now() + make_interval(secs => @ttl))",
            connection, transaction))
        {
            insert.Parameters.AddWithValue("t", tenant.TenantId);
            insert.Parameters.AddWithValue("h", holdId);
            insert.Parameters.AddWithValue("a", accountId);
            insert.Parameters.AddWithValue("o", (object?)operationId ?? DBNull.Value);
            insert.Parameters.AddWithValue("m", amountMinor);
            insert.Parameters.AddWithValue("c", currency);
            insert.Parameters.AddWithValue("ttl", ttl.TotalSeconds);
            await insert.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return holdId;
    }

    /// <summary>Captures a hold (settles it). Returns false if not active.</summary>
    public async Task<bool> CaptureAsync(TenantContext tenant, Guid holdId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        Guid accountId; string currency; long amount;
        await using (var select = new NpgsqlCommand(
            "SELECT account_id, currency, amount_minor FROM hold WHERE tenant_id=@t AND hold_id=@h AND state='ACTIVE' FOR UPDATE",
            connection, transaction))
        {
            select.Parameters.AddWithValue("t", tenant.TenantId);
            select.Parameters.AddWithValue("h", holdId);
            await using var reader = await select.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
            {
                await transaction.RollbackAsync(cancellationToken).ConfigureAwait(false);
                return false;
            }
            accountId = reader.GetGuid(0);
            currency = reader.GetString(1);
            amount = reader.GetInt64(2);
        }

        await using (var mark = new NpgsqlCommand(
            "UPDATE hold SET state='CAPTURED', resolved_at=now() WHERE tenant_id=@t AND hold_id=@h",
            connection, transaction))
        {
            mark.Parameters.AddWithValue("t", tenant.TenantId);
            mark.Parameters.AddWithValue("h", holdId);
            await mark.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }
        await using (var proj = new NpgsqlCommand(
            "UPDATE balance_projection SET reserved = reserved - @m, updated_at=now() WHERE tenant_id=@t AND account_id=@a AND currency=@c",
            connection, transaction))
        {
            proj.Parameters.AddWithValue("m", amount);
            proj.Parameters.AddWithValue("t", tenant.TenantId);
            proj.Parameters.AddWithValue("a", accountId);
            proj.Parameters.AddWithValue("c", currency);
            await proj.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }
        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return true;
    }

    /// <summary>
    /// Releases a hold. Refused while the linked operation is UNKNOWN (constraint:
    /// no release of an Unknown hold on timeout).
    /// </summary>
    public async Task<bool> ReleaseAsync(TenantContext tenant, Guid holdId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        Guid accountId; string currency; long amount; Guid? operationId;
        await using (var select = new NpgsqlCommand(
            "SELECT account_id, currency, amount_minor, operation_id FROM hold WHERE tenant_id=@t AND hold_id=@h AND state='ACTIVE' FOR UPDATE",
            connection, transaction))
        {
            select.Parameters.AddWithValue("t", tenant.TenantId);
            select.Parameters.AddWithValue("h", holdId);
            await using var reader = await select.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
            {
                await transaction.RollbackAsync(cancellationToken).ConfigureAwait(false);
                return false;
            }
            accountId = reader.GetGuid(0);
            currency = reader.GetString(1);
            amount = reader.GetInt64(2);
            operationId = reader.IsDBNull(3) ? (Guid?)null : reader.GetGuid(3);
        }

        if (operationId is not null)
        {
            await using var check = new NpgsqlCommand(
                "SELECT execution_state FROM operation WHERE tenant_id=@t AND operation_id=@o",
                connection, transaction);
            check.Parameters.AddWithValue("t", tenant.TenantId);
            check.Parameters.AddWithValue("o", operationId.Value);
            var state = (string?)(await check.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false));
            if (state == "UNKNOWN")
            {
                await transaction.RollbackAsync(cancellationToken).ConfigureAwait(false);
                return false; // Unknown keeps its hold
            }
        }

        await using (var mark = new NpgsqlCommand(
            "UPDATE hold SET state='RELEASED', resolved_at=now() WHERE tenant_id=@t AND hold_id=@h",
            connection, transaction))
        {
            mark.Parameters.AddWithValue("t", tenant.TenantId);
            mark.Parameters.AddWithValue("h", holdId);
            await mark.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }
        await using (var proj = new NpgsqlCommand(
            "UPDATE balance_projection SET reserved = reserved - @m, updated_at=now() WHERE tenant_id=@t AND account_id=@a AND currency=@c",
            connection, transaction))
        {
            proj.Parameters.AddWithValue("m", amount);
            proj.Parameters.AddWithValue("t", tenant.TenantId);
            proj.Parameters.AddWithValue("a", accountId);
            proj.Parameters.AddWithValue("c", currency);
            await proj.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }
        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return true;
    }
}
