using System.Security.Cryptography;
using PayVouch.Core.Crypto;

namespace PayVouch.Providers;

/// <summary>
/// Software crypto provider for TESTS ONLY. Not for production secrets (constraint).
/// Uses established .NET primitives (RSA-PSS, AES-GCM). No new primitives.
/// </summary>
public sealed class SoftwareCryptoProvider : ICryptoProvider, IDisposable
{
    public string ProviderName => "software-test";

    private readonly string _keyId;
    private readonly Dictionary<int, RSA> _signingKeys = new();
    private readonly Dictionary<int, byte[]> _encryptionKeys = new();
    private int _activeVersion = 1;
    private readonly Dictionary<int, string> _states = new();

    public SoftwareCryptoProvider(string keyId = "test-key")
    {
        _keyId = keyId;
        _signingKeys[1] = RSA.Create(2048);
        _encryptionKeys[1] = RandomNumberGenerator.GetBytes(32);
        _states[1] = "ACTIVE";
    }

    public Task<(byte[] Signature, string KeyId, int KeyVersion)> SignAsync(byte[] data, CancellationToken cancellationToken = default)
    {
        EnsureActive(_activeVersion);
        var signature = _signingKeys[_activeVersion].SignData(data, HashAlgorithmName.SHA256, RSASignaturePadding.Pss);
        return Task.FromResult((signature, _keyId, _activeVersion));
    }

    public Task<bool> VerifyAsync(byte[] data, byte[] signature, string keyId, int keyVersion, CancellationToken cancellationToken = default)
    {
        if (keyId != _keyId || !_signingKeys.TryGetValue(keyVersion, out var key) || _states.GetValueOrDefault(keyVersion) == "REVOKED")
            return Task.FromResult(false);
        try
        {
            return Task.FromResult(key.VerifyData(data, signature, HashAlgorithmName.SHA256, RSASignaturePadding.Pss));
        }
        catch (CryptographicException)
        {
            return Task.FromResult(false);
        }
    }

    public Task<ProtectedObject> EncryptAsync(byte[] data, CancellationToken cancellationToken = default)
    {
        EnsureActive(_activeVersion);
        var key = _encryptionKeys[_activeVersion];
        var nonce = RandomNumberGenerator.GetBytes(12);
        var ciphertext = new byte[data.Length];
        var tag = new byte[16];
        using (var aes = new AesGcm(key, 16))
            aes.Encrypt(nonce, data, ciphertext, tag);
        // Format: nonce || tag || ciphertext
        var result = new byte[12 + 16 + ciphertext.Length];
        Buffer.BlockCopy(nonce, 0, result, 0, 12);
        Buffer.BlockCopy(tag, 0, result, 12, 16);
        Buffer.BlockCopy(ciphertext, 0, result, 28, ciphertext.Length);
        return Task.FromResult(new ProtectedObject(result, _keyId, _activeVersion));
    }

    public Task<byte[]?> DecryptAsync(ProtectedObject obj, CancellationToken cancellationToken = default)
    {
        if (obj.Id != _keyId || !_encryptionKeys.TryGetValue(obj.KeyVersion, out var key) || _states.GetValueOrDefault(obj.KeyVersion) == "REVOKED")
            return Task.FromResult<byte[]?>(null);
        var data = obj.Data;
        if (data.Length < 28) return Task.FromResult<byte[]?>(null);
        var nonce = data[..12];
        var tag = data[12..28];
        var ciphertext = data[28..];
        var plaintext = new byte[ciphertext.Length];
        try
        {
            using var aes = new AesGcm(key, 16);
            aes.Decrypt(nonce, ciphertext, tag, plaintext);
            return Task.FromResult<byte[]?>(plaintext);
        }
        catch (CryptographicException)
        {
            return Task.FromResult<byte[]?>(null);
        }
    }

    public Task<KeyVersion> RotateAsync(CancellationToken cancellationToken = default)
    {
        var newVersion = _activeVersion + 1;
        _signingKeys[newVersion] = RSA.Create(2048);
        _encryptionKeys[newVersion] = RandomNumberGenerator.GetBytes(32);
        _states[_activeVersion] = "RETIRED";
        _states[newVersion] = "ACTIVE";
        _activeVersion = newVersion;
        return Task.FromResult(new KeyVersion(_keyId, newVersion, "ACTIVE"));
    }

    public Task RevokeAsync(string keyId, int keyVersion, CancellationToken cancellationToken = default)
    {
        if (keyId == _keyId && _states.ContainsKey(keyVersion))
            _states[keyVersion] = "REVOKED";
        return Task.CompletedTask;
    }

    public Task<IReadOnlyList<KeyVersion>> ListKeysAsync(CancellationToken cancellationToken = default)
    {
        var list = _states.Select(kv => new KeyVersion(_keyId, kv.Key, kv.Value)).ToList();
        return Task.FromResult<IReadOnlyList<KeyVersion>>(list);
    }

    private void EnsureActive(int version)
    {
        if (_states.GetValueOrDefault(version) != "ACTIVE")
            throw new InvalidOperationException($"key version {version} is not active");
    }

    public void Dispose()
    {
        foreach (var key in _signingKeys.Values) key.Dispose();
    }
}
