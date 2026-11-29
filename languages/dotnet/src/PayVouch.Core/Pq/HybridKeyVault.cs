using System.Security.Cryptography;

namespace PayVouch.Core.Pq;

/// <summary>
/// PV-36: encryption-at-rest for hybrid private keys. Wraps <see cref="HybridKeyPair.ExportPrivateKey"/>
/// output with AES-256-GCM. The key-encryption-key (KEK) is supplied by the caller (e.g. from a secret
/// manager per PV-39); this class never stores or derives it.
/// Envelope format (versioned): [version=1][nonce 12B][tag 16B][ciphertext].
/// </summary>
public static class HybridKeyVault
{
    private const byte EnvelopeVersion = 1;
    private const int NonceSize = 12;
    private const int TagSize = 16;

    /// <summary>Encrypts exported private key bytes. Returns the versioned envelope.</summary>
    public static byte[] Protect(byte[] privateKeyBytes, byte[] kek)
    {
        if (kek.Length != 32)
            throw new ArgumentException("KEK must be 32 bytes (AES-256).", nameof(kek));

        var nonce = RandomNumberGenerator.GetBytes(NonceSize);
        var plaintext = privateKeyBytes;
        var ciphertext = new byte[plaintext.Length];
        var tag = new byte[TagSize];

        using var aes = new AesGcm(kek, TagSize);
        aes.Encrypt(nonce, plaintext, ciphertext, tag);

        var envelope = new byte[1 + NonceSize + TagSize + ciphertext.Length];
        envelope[0] = EnvelopeVersion;
        nonce.CopyTo(envelope, 1);
        tag.CopyTo(envelope, 1 + NonceSize);
        ciphertext.CopyTo(envelope, 1 + NonceSize + TagSize);
        return envelope;
    }

    /// <summary>Decrypts an envelope back to private key bytes for <see cref="HybridKeyPair.ImportPrivateKey"/>.</summary>
    public static byte[] Unprotect(byte[] envelope, byte[] kek)
    {
        if (kek.Length != 32)
            throw new ArgumentException("KEK must be 32 bytes (AES-256).", nameof(kek));
        if (envelope.Length < 1 + NonceSize + TagSize || envelope[0] != EnvelopeVersion)
            throw new CryptographicException("Unsupported or truncated key envelope.");

        var nonce = envelope.AsSpan(1, NonceSize);
        var tag = envelope.AsSpan(1 + NonceSize, TagSize);
        var ciphertext = envelope.AsSpan(1 + NonceSize + TagSize);
        var plaintext = new byte[ciphertext.Length];

        using var aes = new AesGcm(kek, TagSize);
        aes.Decrypt(nonce, ciphertext, tag, plaintext);
        return plaintext;
    }
}
