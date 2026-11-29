using System.Security.Cryptography;
using System.Text;
using Npgsql;
using PayVouch.Core.Crypto;
using PayVouch.Core.Storage;

namespace PayVouch.Storage.PostgreSql;

/// <summary>
/// Tokenisation and method references (PV-34). Applications hold opaque references;
/// provider tokens stay encrypted behind them. Token use is tenant-checked.
/// No card data reaches the server.
/// </summary>
public sealed class MethodReferenceStore
{
    private readonly string _connectionString;
    private readonly ICryptoProvider _crypto;

    public MethodReferenceStore(string connectionString, ICryptoProvider crypto)
    {
        _connectionString = connectionString;
        _crypto = crypto;
    }

    /// <summary>Creates an opaque reference for a provider token. Returns the reference ID.</summary>
    public async Task<string> CreateAsync(TenantContext tenant, string provider, string providerToken, CancellationToken cancellationToken = default)
    {
        var referenceId = "pmr_" + Convert.ToBase64String(RandomNumberGenerator.GetBytes(24)).Replace('+', '-').Replace('/', '_').TrimEnd('=');
        var encrypted = await _crypto.EncryptAsync(Encoding.UTF8.GetBytes(providerToken), cancellationToken).ConfigureAwait(false);

        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "INSERT INTO method_reference (tenant_id, reference_id, provider, encrypted_token, key_id, key_version, state) VALUES (@t, @r, @p, @tok, @kid, @kv, 'ACTIVE')",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("r", referenceId);
        command.Parameters.AddWithValue("p", provider);
        command.Parameters.AddWithValue("tok", encrypted.Data);
        command.Parameters.AddWithValue("kid", encrypted.Id);
        command.Parameters.AddWithValue("kv", encrypted.KeyVersion);
        await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false);
        return referenceId;
    }

    /// <summary>Resolves a reference to its provider token. Tenant-checked; returns null if not found/revoked/deleted.</summary>
    public async Task<(string Provider, string Token)?> ResolveAsync(TenantContext tenant, string referenceId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "SELECT provider, encrypted_token, key_id, key_version, state FROM method_reference WHERE tenant_id=@t AND reference_id=@r",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("r", referenceId);
        await using var reader = await command.ExecuteReaderAsync(cancellationToken).ConfigureAwait(false);
        if (!await reader.ReadAsync(cancellationToken).ConfigureAwait(false)) return null;
        var provider = reader.GetString(0);
        var encrypted = reader.GetFieldValue<byte[]>(1);
        var keyId = reader.GetString(2);
        var keyVersion = reader.GetInt32(3);
        var state = reader.GetString(4);
        if (state != "ACTIVE") return null;

        var decrypted = await _crypto.DecryptAsync(new ProtectedObject(encrypted, keyId, keyVersion), cancellationToken).ConfigureAwait(false);
        if (decrypted is null) return null;
        return (provider, Encoding.UTF8.GetString(decrypted));
    }

    /// <summary>Revokes a reference. Token use is tenant-checked.</summary>
    public async Task<bool> RevokeAsync(TenantContext tenant, string referenceId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "UPDATE method_reference SET state='REVOKED', revoked_at=now() WHERE tenant_id=@t AND reference_id=@r AND state='ACTIVE'",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("r", referenceId);
        return await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false) == 1;
    }

    /// <summary>Deletes a reference (crypto-shredding: token is unrecoverable).</summary>
    public async Task<bool> DeleteAsync(TenantContext tenant, string referenceId, CancellationToken cancellationToken = default)
    {
        await using var connection = new NpgsqlConnection(_connectionString);
        await connection.OpenAsync(cancellationToken).ConfigureAwait(false);
        await using var command = new NpgsqlCommand(
            "UPDATE method_reference SET state='DELETED', encrypted_token='\\x'::bytea WHERE tenant_id=@t AND reference_id=@r",
            connection);
        command.Parameters.AddWithValue("t", tenant.TenantId);
        command.Parameters.AddWithValue("r", referenceId);
        return await command.ExecuteNonQueryAsync(cancellationToken).ConfigureAwait(false) == 1;
    }
}

/// <summary>Hosted fields/pages interface. No card data reaches the server.</summary>
public interface IHostedFields
{
    /// <summary>Returns hosted field configuration for a provider. Never accepts card data.</summary>
    HostedFieldsConfig GetConfig(string provider);
}

public sealed record HostedFieldsConfig(string Provider, string FieldsUrl, string PublicKey);

/// <summary>Default hosted fields config. Incompatible provider fails clearly.</summary>
public sealed class DefaultHostedFields : IHostedFields
{
    private static readonly HashSet<string> SupportedProviders = new(StringComparer.OrdinalIgnoreCase) { "paystack", "flutterwave", "fake" };

    public HostedFieldsConfig GetConfig(string provider)
    {
        if (!SupportedProviders.Contains(provider))
            throw new InvalidOperationException($"provider '{provider}' does not support hosted fields");
        return new HostedFieldsConfig(provider, $"https://{provider}.example.com/hosted-fields", "pk_test_" + provider);
    }
}
