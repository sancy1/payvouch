namespace PayVouch.Core.Crypto;

/// <summary>A key version with lifecycle state.</summary>
public sealed record KeyVersion(string Id, int Version, string State); // ACTIVE, RETIRED, REVOKED

/// <summary>A protected object carries its key ID and version.</summary>
public sealed record ProtectedObject(byte[] Data, string Id, int KeyVersion);

/// <summary>
/// Crypto provider interface (PV-35). One interface for signing, verifying,
/// encryption and key lifecycle, backed by platform libraries, cloud key services
/// or hardware security modules. No new primitives or protocols.
/// </summary>
public interface ICryptoProvider
{
    string ProviderName { get; }

    /// <summary>Signs data with the active key version. Returns signature + key version.</summary>
    Task<(byte[] Signature, string KeyId, int KeyVersion)> SignAsync(byte[] data, CancellationToken cancellationToken = default);

    /// <summary>Verifies a signature against a specific key version.</summary>
    Task<bool> VerifyAsync(byte[] data, byte[] signature, string keyId, int keyVersion, CancellationToken cancellationToken = default);

    /// <summary>Encrypts data. Returns ciphertext + key version.</summary>
    Task<ProtectedObject> EncryptAsync(byte[] data, CancellationToken cancellationToken = default);

    /// <summary>Decrypts data with the key version recorded on the object.</summary>
    Task<byte[]?> DecryptAsync(ProtectedObject obj, CancellationToken cancellationToken = default);

    /// <summary>Rotates to a new key version. Old versions remain verifiable until revoked.</summary>
    Task<KeyVersion> RotateAsync(CancellationToken cancellationToken = default);

    /// <summary>Revokes a key version. Revoked keys cannot sign or decrypt.</summary>
    Task RevokeAsync(string keyId, int keyVersion, CancellationToken cancellationToken = default);

    /// <summary>Lists key versions and their states.</summary>
    Task<IReadOnlyList<KeyVersion>> ListKeysAsync(CancellationToken cancellationToken = default);
}
