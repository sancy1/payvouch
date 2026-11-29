using Npgsql;
using PayVouch.Core.Idempotency;
using PayVouch.Core.Operations;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

public enum ReservationKind { Created, Replay, Mismatch }

public sealed record ReservationResult(ReservationKind Kind, Guid? OperationId, PublicRef? PublicRef);

/// <summary>
/// Durable idempotency: atomic reservation of (tenant, key, fingerprint, operationId).
/// The idempotency_key row is the uniqueness record (never expires); response caching is separate.
/// </summary>
public sealed class IdempotencyStore
{
    private readonly string _connectionString;

    public IdempotencyStore(string connectionString) => _connectionString = connectionString;

    /// <summary>
    /// Reserves an idempotency key and creates the operation atomically.
    /// Same key + same fingerprint → Replay with the existing operation.
    /// Same key + different fingerprint → Mismatch (caller maps to 422).
    /// </summary>
    public async Task<ReservationResult> ReserveAsync(TenantContext tenant, string idemKey, string fingerprint,
        Guid intentId, int intentVersion, CancellationToken cancellationToken = default)
    {
        IdempotencyKey.Validate(idemKey);
        var fingerprintBytes = Convert.FromHexString(fingerprint);
        var operationId = Guid.CreateVersion7();
        var publicRef = PublicRef.New();

        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var transaction = await connection.BeginTransactionAsync(cancellationToken).ConfigureAwait(false);

        // Atomic reservation: 0 rows means the key already exists.
        int inserted;
        await using (var reserve = new NpgsqlCommand(
            """
            INSERT INTO idempotency_key (tenant_id, idem_key, fingerprint, operation_id)
            VALUES (@t, @k, @f, @o)
            ON CONFLICT (tenant_id, idem_key) DO NOTHING
            """, connection, transaction))
        {
            reserve.Parameters.AddWithValue("t", tenant.TenantId);
            reserve.Parameters.AddWithValue("k", idemKey);
            reserve.Parameters.AddWithValue("f", fingerprintBytes);
            reserve.Parameters.AddWithValue("o", operationId);
            inserted = await reserve.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        if (inserted == 0)
        {
            await transaction.RollbackAsync(cancellationToken).ConfigureAwait(false);
            await using var lookup = new NpgsqlCommand(
                "SELECT fingerprint, operation_id FROM idempotency_key WHERE tenant_id=@t AND idem_key=@k", connection);
            lookup.Parameters.AddWithValue("t", tenant.TenantId);
            lookup.Parameters.AddWithValue("k", idemKey);
            Guid existingOperationId;
            bool fingerprintMatches;
            await using (var reader = await lookup.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false))
            {
                if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false))
                    throw new InvalidOperationException("Idempotency reservation conflicted but no row found.");
                var existingFingerprint = (byte[])reader.GetValue(0);
                existingOperationId = reader.GetGuid(1);
                fingerprintMatches = existingFingerprint.AsSpan().SequenceEqual(fingerprintBytes);
            }
            if (!fingerprintMatches)
                return new ReservationResult(ReservationKind.Mismatch, null, null);
            // Replay: return the existing operation. The caller fetches its public ref.
            var existingRef = await GetPublicRefAsync(connection, tenant.TenantId, existingOperationId, cancellationToken).ConfigureAwait(false);
            return new ReservationResult(ReservationKind.Replay, existingOperationId, existingRef);
        }

        await using (var op = new NpgsqlCommand(
            """
            INSERT INTO operation (tenant_id, operation_id, public_ref, intent_id, intent_version, execution_state)
            VALUES (@t, @o, @r, @i, @v, 'CREATED')
            """, connection, transaction))
        {
            op.Parameters.AddWithValue("t", tenant.TenantId);
            op.Parameters.AddWithValue("o", operationId);
            op.Parameters.AddWithValue("r", publicRef.Value);
            op.Parameters.AddWithValue("i", intentId);
            op.Parameters.AddWithValue("v", intentVersion);
            await op.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        }

        await transaction.CommitAsync(cancellationToken).ConfigureAwait(false);
        return new ReservationResult(ReservationKind.Created, operationId, publicRef);
    }

    private static async Task<PublicRef?> GetPublicRefAsync(NpgsqlConnection connection, Guid tenantId, Guid operationId, CancellationToken cancellationToken)
    {
        await using var cmd = new NpgsqlCommand(
            "SELECT public_ref FROM operation WHERE tenant_id=@t AND operation_id=@o", connection);
        cmd.Parameters.AddWithValue("t", tenantId);
        cmd.Parameters.AddWithValue("o", operationId);
        var result = await cmd.ExecuteScalarAsync(cancellationToken).ConfigureAwait(false);
        return result is string s ? PublicRef.Parse(s) : null;
    }
}
