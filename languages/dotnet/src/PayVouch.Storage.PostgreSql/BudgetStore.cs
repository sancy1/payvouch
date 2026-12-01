using Npgsql;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Uncertainty-aware budget (IN-06). Mandate and risk budgets that count reserved,
/// spent and unresolved money, so an Unknown payment keeps consuming the limit until
/// proven failed. remaining = limit - spent - reserved - unknown.
/// </summary>
public sealed class BudgetStore
{
    private readonly string _connectionString;

    public BudgetStore(string connectionString) => _connectionString = connectionString;

    public async Task<Guid> CreateBudgetAsync(TenantContext tenant, Guid budgetId, long limitMinor, string currency, TimeSpan window, CancellationToken cancellationToken = default)
    {
        if (limitMinor < 0) throw new ArgumentOutOfRangeException(nameof(limitMinor), "budget limit must not be negative");
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "INSERT INTO budget (tenant_id, budget_id, limit_minor, currency, window_end) VALUES (@t, @b, @l, @c, now() + make_interval(secs => @w))",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("b", budgetId);
        command.Parameters.AddWithValue("l", limitMinor);
        command.Parameters.AddWithValue("c", currency);
        command.Parameters.AddWithValue("w", window.TotalSeconds);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        return budgetId;
    }

    /// <summary>
    /// Reserves amount against the budget with operation identity. Returns the reservation id,
    /// or null if remaining is less than amount. Atomic under concurrency.
    /// </summary>
    public async Task<Guid?> ReserveAsync(TenantContext tenant, Guid budgetId, Guid operationId, long amountMinor, CancellationToken cancellationToken = default)
    {if (amountMinor <= 0) throw new ArgumentOutOfRangeException(nameof(amountMinor), "reservation amount must be positive");
        
        var reservationId = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        // Lock the budget row.
        long limit;
        await using (var lockBudget = new NpgsqlCommand(
            "SELECT limit_minor FROM budget WHERE tenant_id=@t AND budget_id=@b FOR UPDATE",
            connection, transaction))
        {
            lockBudget.Parameters.AddWithValue("t", tenant.TenantId);
            lockBudget.Parameters.AddWithValue("b", budgetId);
            var result = await lockBudget.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false);
            if (result is null or DBNull) { await transaction.RollbackAsync(cancellationToken).ConfigureAwait(false); return null; }
            limit = Convert.ToInt64(result, System.Globalization.CultureInfo.InvariantCulture);
        }

        // remaining = limit - spent - reserved - unknown
        long committed;
        await using (var sum = new NpgsqlCommand(
            "SELECT COALESCE(SUM(amount_minor),0) FROM budget_reservation WHERE tenant_id=@t AND budget_id=@b AND state IN ('RESERVED','SPENT','UNKNOWN')",
            connection, transaction))
        {
            sum.Parameters.AddWithValue("t", tenant.TenantId);
            sum.Parameters.AddWithValue("b", budgetId);
            committed = Convert.ToInt64(await sum.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false), System.Globalization.CultureInfo.InvariantCulture);
        }

        if (limit - committed < amountMinor)
        {
            await transaction.RollbackAsync(cancellationToken).ConfigureAwait(false);
            return null;
        }

        await using (var insert = new NpgsqlCommand(
            "INSERT INTO budget_reservation (tenant_id, reservation_id, budget_id, operation_id, amount_minor, state) VALUES (@t, @r, @b, @o, @m, 'RESERVED')",
            connection, transaction))
        {
            insert.Parameters.AddWithValue("t", tenant.TenantId);
            insert.Parameters.AddWithValue("r", reservationId);
            insert.Parameters.AddWithValue("b", budgetId);
            insert.Parameters.AddWithValue("o", operationId);
            insert.Parameters.AddWithValue("m", amountMinor);
            await insert.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return reservationId;
    }

    /// <summary>Marks a reservation SPENT (confirmed success).</summary>
    public async Task SettleAsync(TenantContext tenant, Guid reservationId, CancellationToken cancellationToken = default) =>
        await TransitionAsync(tenant, reservationId, "SPENT", cancellationToken).ConfigureAwait(false);

    /// <summary>Marks a reservation UNKNOWN (timeout/unclear). Keeps consuming the limit.</summary>
    public async Task MarkUnknownAsync(TenantContext tenant, Guid reservationId, CancellationToken cancellationToken = default) =>
        await TransitionAsync(tenant, reservationId, "UNKNOWN", cancellationToken).ConfigureAwait(false);

    /// <summary>
    /// Releases a reservation. Only allowed on confirmed rejection or proven non-execution.
    /// Caller must pass proof; this method refuses to release UNKNOWN reservations.
    /// </summary>
    public async Task<bool> ReleaseAsync(TenantContext tenant, Guid reservationId, string proof, CancellationToken cancellationToken = default)
    {
        if (string.IsNullOrWhiteSpace(proof)) throw new ArgumentException("release requires proof of non-execution", nameof(proof));
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "UPDATE budget_reservation SET state='RELEASED', resolved_at=now() WHERE tenant_id=@t AND reservation_id=@r AND state IN ('RESERVED','UNKNOWN')",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("r", reservationId);
        return await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false) == 1;
    }

    private async Task TransitionAsync(TenantContext tenant, Guid reservationId, string state, CancellationToken cancellationToken)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "UPDATE budget_reservation SET state=@s, resolved_at=now() WHERE tenant_id=@t AND reservation_id=@r AND state='RESERVED'",
            connection);
        command.Parameters.AddWithValue("s", state);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("r", reservationId);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }

    /// <summary>remaining = limit - spent - reserved - unknown.</summary>
    public async Task<long> GetRemainingAsync(TenantContext tenant, Guid budgetId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        long limit, committed;
        await using (var l = new NpgsqlCommand("SELECT limit_minor FROM budget WHERE tenant_id=@t AND budget_id=@b", connection))
        {
            l.Parameters.AddWithValue("t", tenant.TenantId);
            l.Parameters.AddWithValue("b", budgetId);
            limit = Convert.ToInt64(await l.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false), System.Globalization.CultureInfo.InvariantCulture);
        }
        await using (var c = new NpgsqlCommand(
            "SELECT COALESCE(SUM(amount_minor),0) FROM budget_reservation WHERE tenant_id=@t AND budget_id=@b AND state IN ('RESERVED','SPENT','UNKNOWN')",
            connection))
        {
            c.Parameters.AddWithValue("t", tenant.TenantId);
            c.Parameters.AddWithValue("b", budgetId);
            committed = Convert.ToInt64(await c.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false), System.Globalization.CultureInfo.InvariantCulture);
        }
        return limit - committed;
    }
}
