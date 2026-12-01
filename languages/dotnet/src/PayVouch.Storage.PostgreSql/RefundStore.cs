using Npgsql;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

public sealed record Refund(Guid RefundId, Guid TenantId, Guid OperationId, Guid OriginalOperationId, long AmountMinor, string Currency, string State, string? ProviderRef);

public sealed record Dispute(Guid DisputeId, Guid TenantId, Guid OperationId, string ProviderId, long AmountMinor, string Currency, string Reason, string State, DateTimeOffset Deadline);

/// <summary>
/// Refunds and disputes (PV-16). Refund is its own operation. Refundable amount is
/// reserved atomically, counting pending and Unknown refunds. Concurrent refunds never
/// exceed captured. Refund timeout is Unknown.
/// </summary>
public sealed class RefundStore
{
    private readonly string _connectionString;

    public RefundStore(string connectionString) => _connectionString = connectionString;

    /// <summary>
    /// Reserves a refund atomically: captured - (succeeded + pending + unknown) >= amount.
    /// Returns the refund id, or null if insufficient refundable amount.
    /// </summary>
    public async Task<Guid?> ReserveAsync(
        TenantContext tenant, Guid refundOperationId, Guid originalOperationId, long amountMinor, string currency,
        CancellationToken cancellationToken = default)
    {
        if (amountMinor <= 0) throw new ArgumentOutOfRangeException(nameof(amountMinor), "refund amount must be positive");
        var refundId = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        // Serialize reservations per original operation.
        await using (var lockOp = new NpgsqlCommand(
            "SELECT 1 FROM operation WHERE tenant_id=@t AND operation_id=@o FOR UPDATE",
            connection, transaction))
        {
            lockOp.Parameters.AddWithValue("t", tenant.TenantId);
            lockOp.Parameters.AddWithValue("o", originalOperationId);
            await lockOp.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        // Captured amount from the original operation's intent.
        long captured;
        await using (var cap = new NpgsqlCommand(
            """
            SELECT pi.amount_minor FROM operation o JOIN payment_intent pi
              ON pi.tenant_id=o.tenant_id AND pi.intent_id=o.intent_id AND pi.version=o.intent_version
            WHERE o.tenant_id=@t AND o.operation_id=@o
            """, connection, transaction))
        {
            cap.Parameters.AddWithValue("t", tenant.TenantId);
            cap.Parameters.AddWithValue("o", originalOperationId);
            var result = await cap.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false);
            if (result is null or DBNull) { await transaction.RollbackAsync(cancellationToken).ConfigureAwait(false); return null; }
            captured = Convert.ToInt64(result, System.Globalization.CultureInfo.InvariantCulture);
        }

        // Already refunded or reserved (pending + unknown count against refundable).
        long committed;
        await using (var sum = new NpgsqlCommand(
            "SELECT COALESCE(SUM(amount_minor),0) FROM refund WHERE tenant_id=@t AND original_operation_id=@o AND state IN ('PENDING','UNKNOWN','SUCCEEDED')",
            connection, transaction))
        {
            sum.Parameters.AddWithValue("t", tenant.TenantId);
            sum.Parameters.AddWithValue("o", originalOperationId);
            committed = Convert.ToInt64(await sum.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false), System.Globalization.CultureInfo.InvariantCulture);
        }

        if (captured - committed < amountMinor)
        {
            await transaction.RollbackAsync(cancellationToken).ConfigureAwait(false);
            return null;
        }

        await using (var insert = new NpgsqlCommand(
            "INSERT INTO refund (tenant_id, refund_id, operation_id, original_operation_id, amount_minor, currency, state) VALUES (@t, @r, @o, @orig, @m, @c, 'PENDING')",
            connection, transaction))
        {
            insert.Parameters.AddWithValue("t", tenant.TenantId);
            insert.Parameters.AddWithValue("r", refundId);
            insert.Parameters.AddWithValue("o", refundOperationId);
            insert.Parameters.AddWithValue("orig", originalOperationId);
            insert.Parameters.AddWithValue("m", amountMinor);
            insert.Parameters.AddWithValue("c", currency);
            await insert.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return refundId;
    }

    /// <summary>Marks a refund SUCCEEDED or FAILED. Timeout/unclear → UNKNOWN (never FAILED).</summary>
    public async Task MarkAsync(TenantContext tenant, Guid refundId, string state, string? providerRef = null, CancellationToken cancellationToken = default)
    {
        if (state is not ("SUCCEEDED" or "FAILED" or "UNKNOWN")) throw new ArgumentException("invalid state", nameof(state));
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "UPDATE refund SET state=@s, provider_ref=@p, resolved_at=CASE WHEN @s='PENDING' THEN NULL ELSE now() END WHERE tenant_id=@t AND refund_id=@r",
            connection);
        command.Parameters.AddWithValue("s", state);
        command.Parameters.AddWithValue("p", (object?)providerRef ?? DBNull.Value);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("r", refundId);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }

    public async Task<Refund?> GetAsync(TenantContext tenant, Guid refundId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT refund_id, operation_id, original_operation_id, amount_minor, currency, state, provider_ref FROM refund WHERE tenant_id=@t AND refund_id=@r",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("r", refundId);
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) return null;
        return new Refund(reader.GetGuid(0), tenant.TenantId, reader.GetGuid(1), reader.GetGuid(2),
            reader.GetInt64(3), reader.GetString(4), reader.GetString(5), reader.IsDBNull(6) ? null : reader.GetString(6));
    }

    /// <summary>Records a dispute with a deadline.</summary>
    public async Task<Guid> RecordDisputeAsync(TenantContext tenant, Guid disputeId, Guid operationId, string providerId, long amountMinor, string currency, string reason, DateTimeOffset deadline, CancellationToken cancellationToken = default)
    {
        if (amountMinor <= 0) throw new ArgumentOutOfRangeException(nameof(amountMinor), "dispute amount must be positive");
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "INSERT INTO dispute (tenant_id, dispute_id, operation_id, provider_id, amount_minor, currency, reason, state, deadline) VALUES (@t, @d, @o, @p, @m, @c, @r, 'OPEN', @dl)",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("d", disputeId);
        command.Parameters.AddWithValue("o", operationId);
        command.Parameters.AddWithValue("p", providerId);
        command.Parameters.AddWithValue("m", amountMinor);
        command.Parameters.AddWithValue("c", currency);
        command.Parameters.AddWithValue("r", reason);
        command.Parameters.AddWithValue("dl", deadline);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        return disputeId;
    }
}
