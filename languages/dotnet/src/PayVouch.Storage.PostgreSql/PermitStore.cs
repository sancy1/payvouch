using System.Text.Json;
using Npgsql;
using PayVouch.Core.Permits;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Execution Permit store (specification/permit.md). At most one unconsumed permit per
/// operation; consumption and the new attempt commit in one transaction.
/// </summary>
public sealed class PermitStore
{
    private readonly string _connectionString;

    public PermitStore(string connectionString) => _connectionString = connectionString;

    /// <summary>Issues a permit if the profile and evidence kind allow it. Returns null if not allowed.</summary>
    public async Task<Permit?> IssueAsync(
        TenantContext tenant, Guid operationId, byte[] intentDigest, long amountMinor, string currency,
        string providerId, PermitEvidenceKind evidenceKind, string evidenceRef,
        ProviderProfile? profile, DateTimeOffset expiresAt, CancellationToken cancellationToken = default)
    {
        if (!PermitPolicy.CanIssue(profile, evidenceKind)) return null;

        var permit = new Permit(Guid.NewGuid(), tenant.TenantId, operationId, intentDigest,
            amountMinor, currency, providerId, evidenceKind, evidenceRef, expiresAt, null, null);

        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            """
            INSERT INTO execution_permit
              (tenant_id, permit_id, operation_id, intent_digest, provider_id, evidence, expires_at, amount_minor, currency)
            VALUES (@t, @p, @o, @d, @pr, @e::jsonb, @x, @a, @c)
            """, connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("p", permit.PermitId);
        command.Parameters.AddWithValue("o", operationId);
        command.Parameters.AddWithValue("d", intentDigest);
        command.Parameters.AddWithValue("pr", providerId);
        command.Parameters.AddWithValue("e", JsonSerializer.Serialize(new { kind = evidenceKind.ToString(), @ref = evidenceRef }));
        command.Parameters.AddWithValue("x", expiresAt);
        command.Parameters.AddWithValue("a", amountMinor);
        command.Parameters.AddWithValue("c", currency);
        try
        {
            await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }
        catch (PostgresException ex) when (ex.SqlState == "23505")
        {
            return null; // one_open_permit: an open permit already exists
        }
        return permit;
    }

    /// <summary>
    /// Consumes a permit and creates the new attempt in one transaction.
    /// Throws InvalidOperationException if the permit is missing, expired, consumed, revoked,
    /// or bound to different operation/intent/amount/currency/provider.
    /// </summary>
    public async Task<PermitConsumption> ConsumeAsync(
        TenantContext tenant, Guid permitId, Guid operationId, byte[] intentDigest,
        long amountMinor, string currency, string providerId, string providerRequestRef,
        CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        await using (var select = new NpgsqlCommand(
            """
            SELECT operation_id, intent_digest, provider_id, expires_at, consumed_at, revoked_at, amount_minor, currency
            FROM execution_permit WHERE tenant_id=@t AND permit_id=@p FOR UPDATE
            """, connection, transaction))
        {
            select.Parameters.AddWithValue("t", tenant.TenantId);
            select.Parameters.AddWithValue("p", permitId);
            await using var reader = await select.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
            if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
                throw new InvalidOperationException("permit not found");
            var permitOperationId = reader.GetGuid(0);
            var permitDigest = (byte[])reader[1];
            var permitProvider = reader.GetString(2);
            var expiresAt = reader.GetFieldValue<DateTimeOffset>(3);
            var consumedAt = reader.IsDBNull(4) ? (DateTimeOffset?)null : reader.GetFieldValue<DateTimeOffset>(4);
            var revokedAt = reader.IsDBNull(5) ? (DateTimeOffset?)null : reader.GetFieldValue<DateTimeOffset>(5);
            var permitAmount = reader.IsDBNull(6) ? (long?)null : reader.GetInt64(6);
            var permitCurrency = reader.IsDBNull(7) ? null : reader.GetString(7);

            if (permitOperationId != operationId) throw new InvalidOperationException("permit bound to a different operation");
            if (!permitDigest.AsSpan().SequenceEqual(intentDigest)) throw new InvalidOperationException("permit bound to a different intent digest");
            if (permitProvider != providerId) throw new InvalidOperationException("permit bound to a different provider");
            if (permitAmount is not null && permitAmount != amountMinor) throw new InvalidOperationException("permit bound to a different amount");
            if (permitCurrency is not null && permitCurrency != currency) throw new InvalidOperationException("permit bound to a different currency");
            if (consumedAt is not null) throw new InvalidOperationException("permit already consumed");
            if (revokedAt is not null) throw new InvalidOperationException("permit revoked");
            if (expiresAt <= DateTimeOffset.UtcNow) throw new InvalidOperationException("permit expired");
        }

        await using (var consume = new NpgsqlCommand(
            "UPDATE execution_permit SET consumed_at=now() WHERE tenant_id=@t AND permit_id=@p AND consumed_at IS NULL",
            connection, transaction))
        {
            consume.Parameters.AddWithValue("t", tenant.TenantId);
            consume.Parameters.AddWithValue("p", permitId);
            var affected = await consume.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
            if (affected != 1) throw new InvalidOperationException("permit already consumed");
        }

        int attemptNo;
        long fencingToken;
        await using (var next = new NpgsqlCommand(
            "SELECT COALESCE(MAX(attempt_no),0)+1 FROM attempt WHERE tenant_id=@t AND operation_id=@o",
            connection, transaction))
        {
            next.Parameters.AddWithValue("t", tenant.TenantId);
            next.Parameters.AddWithValue("o", operationId);
            attemptNo = Convert.ToInt32(await next.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false), System.Globalization.CultureInfo.InvariantCulture);
        }
        await using (var fence = new NpgsqlCommand(
            "SELECT COALESCE(MAX(fencing_token),0)+1 FROM attempt WHERE tenant_id=@t AND operation_id=@o",
            connection, transaction))
        {
            fence.Parameters.AddWithValue("t", tenant.TenantId);
            fence.Parameters.AddWithValue("o", operationId);
            fencingToken = Convert.ToInt64(await fence.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false), System.Globalization.CultureInfo.InvariantCulture);
        }

        await using (var insert = new NpgsqlCommand(
            """
            INSERT INTO attempt (tenant_id, operation_id, attempt_no, provider_id, provider_request_ref, dispatch_state, fencing_token)
            VALUES (@t, @o, @n, @p, @pr, 'PREPARED', @f)
            """, connection, transaction))
        {
            insert.Parameters.AddWithValue("t", tenant.TenantId);
            insert.Parameters.AddWithValue("o", operationId);
            insert.Parameters.AddWithValue("n", attemptNo);
            insert.Parameters.AddWithValue("p", providerId);
            insert.Parameters.AddWithValue("pr", providerRequestRef);
            insert.Parameters.AddWithValue("f", fencingToken);
            await insert.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return new PermitConsumption(permitId, operationId, attemptNo, fencingToken);
    }
}

public sealed record PermitConsumption(Guid PermitId, Guid OperationId, int AttemptNo, long FencingToken);
