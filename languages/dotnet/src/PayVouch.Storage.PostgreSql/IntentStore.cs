using System.Security.Cryptography;
using System.Text;
using Npgsql;
using PayVouch.Core.Intents;

namespace PayVouch.Storage.PostgreSql;

/// <summary>A persisted intent row: the canonical form and its digest.</summary>
public sealed record StoredIntent(Guid TenantId, Guid IntentId, int Version, string CanonicalJson, string Digest, int CanonVersion);

/// <summary>Persists payment intents (append-only per version) to PostgreSQL.</summary>
public sealed class PostgresIntentStore
{
    private readonly string _connectionString;

    public PostgresIntentStore(string connectionString) => _connectionString = connectionString;

    public async Task SaveAsync(PaymentIntent intent, CancellationToken cancellationToken = default)
    {
        var canonical = intent.ToCanonicalJson();
        var digestBytes = SHA256.HashData(Encoding.UTF8.GetBytes(canonical));
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            """
            INSERT INTO payment_intent
              (tenant_id, intent_id, version, amount_minor, currency, canonical_json, digest, canon_version, expires_at)
            VALUES (@t, @i, @v, @a, @c, @j, @d, @cv, @e)
            ON CONFLICT (tenant_id, intent_id, version) DO NOTHING
            """, connection);
        command.Parameters.AddWithValue("t", intent.TenantId);
        command.Parameters.AddWithValue("i", intent.IntentId);
        command.Parameters.AddWithValue("v", intent.Version);
        command.Parameters.AddWithValue("a", intent.Amount.MinorUnits);
        command.Parameters.AddWithValue("c", intent.Amount.Currency.Code);
        command.Parameters.AddWithValue("j", canonical);
        command.Parameters.AddWithValue("d", digestBytes);
        command.Parameters.AddWithValue("cv", PaymentIntent.CanonVersion);
        command.Parameters.AddWithValue("e", (object?)intent.ExpiresAt ?? DBNull.Value);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
    }

    public async Task<StoredIntent?> GetAsync(Guid tenantId, Guid intentId, int version, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT canonical_json, digest, canon_version FROM payment_intent WHERE tenant_id=@t AND intent_id=@i AND version=@v",
            connection);
        command.Parameters.AddWithValue("t", tenantId);
        command.Parameters.AddWithValue("i", intentId);
        command.Parameters.AddWithValue("v", version);
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) return null;
        var digestBytes = (byte[])reader.GetValue(1);
        return new StoredIntent(tenantId, intentId, version, reader.GetString(0),
            Convert.ToHexString(digestBytes).ToLowerInvariant(), reader.GetInt32(2));
    }
}
