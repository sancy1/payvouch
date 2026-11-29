using PayVouch.Core.Crypto;

namespace PayVouch.Providers;

/// <summary>Minimal KMS client abstraction. Real implementations need credentials.</summary>
public interface IKmsClient
{
    Task<byte[]> SignAsync(string keyId, int version, byte[] data, CancellationToken cancellationToken = default);
    Task<bool> VerifyAsync(string keyId, int version, byte[] data, byte[] signature, CancellationToken cancellationToken = default);
    Task<byte[]> EncryptAsync(string keyId, int version, byte[] data, CancellationToken cancellationToken = default);
    Task<byte[]?> DecryptAsync(string keyId, int version, byte[] data, CancellationToken cancellationToken = default);
    Task RotateAsync(string keyId, CancellationToken cancellationToken = default);
    Task RevokeAsync(string keyId, int version, CancellationToken cancellationToken = default);
    Task<IReadOnlyList<KeyVersion>> ListKeysAsync(string keyId, CancellationToken cancellationToken = default);
}

/// <summary>
/// Cloud KMS / PKCS#11 crypto provider (PV-35). Delegates to an IKmsClient.
/// Software keys are not for production secrets; this provider is for platform key services.
/// </summary>
public sealed class CloudKmsCryptoProvider : ICryptoProvider
{
    public string ProviderName => "cloud-kms";

    private readonly IKmsClient _client;
    private readonly string _keyId;
    private int _activeVersion = 1;

    public CloudKmsCryptoProvider(IKmsClient client, string keyId)
    {
        _client = client;
        _keyId = keyId;
    }

    public async Task<(byte[] Signature, string KeyId, int KeyVersion)> SignAsync(byte[] data, CancellationToken cancellationToken = default)
    {
        var signature = await _client.SignAsync(_keyId, _activeVersion, data, cancellationToken).ConfigureAwait(false);
        return (signature, _keyId, _activeVersion);
    }

    public Task<bool> VerifyAsync(byte[] data, byte[] signature, string keyId, int keyVersion, CancellationToken cancellationToken = default) =>
        _client.VerifyAsync(keyId, keyVersion, data, signature, cancellationToken);

    public async Task<ProtectedObject> EncryptAsync(byte[] data, CancellationToken cancellationToken = default)
    {
        var ciphertext = await _client.EncryptAsync(_keyId, _activeVersion, data, cancellationToken).ConfigureAwait(false);
        return new ProtectedObject(ciphertext, _keyId, _activeVersion);
    }

    public async Task<byte[]?> DecryptAsync(ProtectedObject obj, CancellationToken cancellationToken = default) =>
        await _client.DecryptAsync(obj.Id, obj.KeyVersion, obj.Data, cancellationToken).ConfigureAwait(false);

    public async Task<KeyVersion> RotateAsync(CancellationToken cancellationToken = default)
    {
        await _client.RotateAsync(_keyId, cancellationToken).ConfigureAwait(false);
        _activeVersion++;
        return new KeyVersion(_keyId, _activeVersion, "ACTIVE");
    }

    public Task RevokeAsync(string keyId, int keyVersion, CancellationToken cancellationToken = default) =>
        _client.RevokeAsync(keyId, keyVersion, cancellationToken);

    public Task<IReadOnlyList<KeyVersion>> ListKeysAsync(CancellationToken cancellationToken = default) =>
        _client.ListKeysAsync(_keyId, cancellationToken);
}

/// <summary>Fake KMS client for tests. Simulates outage.</summary>
public sealed class FakeKmsClient : IKmsClient
{
    public bool Outage { get; set; }
    private readonly Dictionary<(string, int), byte[]> _keys = new();
    private int _version = 1;

    private void EnsureUp()
    {
        if (Outage) throw new InvalidOperationException("KMS unavailable");
    }

    public Task<byte[]> SignAsync(string keyId, int version, byte[] data, CancellationToken cancellationToken = default)
    {
        EnsureUp();
        // Fake: return data reversed as "signature".
        return Task.FromResult(data.Reverse().ToArray());
    }

    public Task<bool> VerifyAsync(string keyId, int version, byte[] data, byte[] signature, CancellationToken cancellationToken = default)
    {
        EnsureUp();
        return Task.FromResult(signature.SequenceEqual(data.Reverse()));
    }

    public Task<byte[]> EncryptAsync(string keyId, int version, byte[] data, CancellationToken cancellationToken = default)
    {
        EnsureUp();
        return Task.FromResult(data.Reverse().ToArray());
    }

    public Task<byte[]?> DecryptAsync(string keyId, int version, byte[] data, CancellationToken cancellationToken = default)
    {
        EnsureUp();
        return Task.FromResult<byte[]?>(data.Reverse().ToArray());
    }

    public Task RotateAsync(string keyId, CancellationToken cancellationToken = default)
    {
        EnsureUp();
        _version++;
        return Task.CompletedTask;
    }

    public Task RevokeAsync(string keyId, int version, CancellationToken cancellationToken = default)
    {
        EnsureUp();
        return Task.CompletedTask;
    }

    public Task<IReadOnlyList<KeyVersion>> ListKeysAsync(string keyId, CancellationToken cancellationToken = default)
    {
        EnsureUp();
        return Task.FromResult<IReadOnlyList<KeyVersion>>(new[] { new KeyVersion(keyId, _version, "ACTIVE") });
    }
}
