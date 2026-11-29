using Npgsql;
using PayVouch.Core.Security;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>Nonce store for replay protection. Nonces are single-use and expire.</summary>
public sealed class NonceStore
{
    private readonly string _connectionString;

    public NonceStore(string connectionString) => _connectionString = connectionString;

    /// <summary>Attempts to record a nonce. Returns false if already used (replay).</summary>
    public async Task<bool> TryRecordAsync(TenantContext tenant, string nonce, TimeSpan ttl, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "INSERT INTO message_nonce (tenant_id, nonce, expires_at) VALUES (@t, @n, now() + make_interval(secs => @ttl)) ON CONFLICT DO NOTHING",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("n", nonce);
        command.Parameters.AddWithValue("ttl", ttl.TotalSeconds);
        return await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false) == 1;
    }

    /// <summary>Verifies a signed message: signature valid, nonce fresh, timestamp within skew.</summary>
    public async Task<bool> VerifyAsync(TenantContext tenant, SignedMessage message, byte[] key, TimeSpan nonceTtl, long maxSkewMs = ClockHealth.MaxSkewMs, CancellationToken cancellationToken = default)
    {
        if (!MessageSigner.Verify(message, key)) return false; // alteration
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        if (Math.Abs(now - message.TimestampUnixMs) > maxSkewMs) return false; // skew
        return await TryRecordAsync(tenant, message.Nonce, nonceTtl, cancellationToken).ConfigureAwait(false); // replay
    }
}
