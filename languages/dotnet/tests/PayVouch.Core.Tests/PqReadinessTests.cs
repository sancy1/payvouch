using System.Text;
using PayVouch.Core.Pq;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P5.4-S1-U/I/S: post-quantum readiness â€” real ML-DSA-65 hybrid signatures (PV-36).</summary>
public class PqReadinessTests
{
    private static byte[] Data(string s) => Encoding.UTF8.GetBytes(s);

    [Fact]
    public void Hybrid_sign_verify_roundtrip()
    {
        using var keys = HybridKeyPair.Generate();
        var publicKey = keys.ExportPublicKey();
        var sig = keys.Sign(Data("receipt-data"));

        Assert.Equal(HybridKeyPair.AlgorithmId, sig.Algorithm);
        Assert.NotNull(sig.ClassicalSignature);
        Assert.NotNull(sig.PqSignature);
        Assert.True(HybridKeyPair.Verify(Data("receipt-data"), sig, publicKey));
    }

    [Fact]
    public void Tampered_message_fails()
    {
        using var keys = HybridKeyPair.Generate();
        var sig = keys.Sign(Data("original"));
        Assert.False(HybridKeyPair.Verify(Data("tampered"), sig, keys.ExportPublicKey()));
    }

    [Fact]
    public void Tampered_signature_fails()
    {
        using var keys = HybridKeyPair.Generate();
        var sig = keys.Sign(Data("data"));
        var tampered = sig with { PqSignature = Convert.ToBase64String(new byte[3309]) };
        Assert.False(HybridKeyPair.Verify(Data("data"), tampered, keys.ExportPublicKey()));
    }

    [Fact]
    public void Wrong_public_key_fails()
    {
        using var keysA = HybridKeyPair.Generate();
        using var keysB = HybridKeyPair.Generate();
        var sig = keysA.Sign(Data("data"));
        Assert.False(HybridKeyPair.Verify(Data("data"), sig, keysB.ExportPublicKey()));
    }

    [Fact]
    public void Private_key_export_import_roundtrip()
    {
        using var keys = HybridKeyPair.Generate();
        var privateBytes = keys.ExportPrivateKey();
        var publicBytes = keys.ExportPublicKey();
        using var restored = HybridKeyPair.ImportPrivateKey(privateBytes);

        var sig = restored.Sign(Data("persisted"));
        Assert.True(HybridKeyPair.Verify(Data("persisted"), sig, publicBytes));
    }

    [Fact]
    public void Signature_sizes_match_fips204()
    {
        using var keys = HybridKeyPair.Generate();
        var sig = keys.Sign(Data("size-check"));
        // ML-DSA-65 signature is exactly 3309 bytes (FIPS 204).
        Assert.Equal(3309, Convert.FromBase64String(sig.PqSignature).Length);
    }

    [Fact]
    public void Measurements_reflect_real_sizes()
    {
        var measurements = PqReadiness.Measure();
        Assert.True(measurements.SignatureSizeBytes >= 3309);
        Assert.True(measurements.VerificationLatencyMs > 0);
    }

    [Fact]
    public void Private_key_encryption_at_rest_roundtrip()
    {
        var kek = new byte[32];
        System.Security.Cryptography.RandomNumberGenerator.Fill(kek);
        using var keys = HybridKeyPair.Generate();
        var publicBytes = keys.ExportPublicKey();

        var envelope = HybridKeyVault.Protect(keys.ExportPrivateKey(), kek);
        Assert.NotEqual(keys.ExportPrivateKey(), envelope); // encrypted, not plaintext

        var restoredBytes = HybridKeyVault.Unprotect(envelope, kek);
        using var restored = HybridKeyPair.ImportPrivateKey(restoredBytes);
        var sig = restored.Sign(Data("vault"));
        Assert.True(HybridKeyPair.Verify(Data("vault"), sig, publicBytes));
    }

    [Fact]
    public void Wrong_kek_fails_decryption()
    {
        var kek = new byte[32];
        var wrongKek = new byte[32];
        System.Security.Cryptography.RandomNumberGenerator.Fill(kek);
        System.Security.Cryptography.RandomNumberGenerator.Fill(wrongKek);
        using var keys = HybridKeyPair.Generate();
        var envelope = HybridKeyVault.Protect(keys.ExportPrivateKey(), kek);
        Assert.ThrowsAny<System.Security.Cryptography.CryptographicException>(() => HybridKeyVault.Unprotect(envelope, wrongKek));
    }

    [Fact]
    public void Ml_kem_encapsulate_decapsulate_roundtrip()
    {
        using var keys = KemKeyPair.Generate();
        var publicBytes = keys.ExportPublicKey();
        var (ciphertext, sharedSecret) = KemKeyPair.Encapsulate(publicBytes);
        var recovered = keys.Decapsulate(ciphertext);
        Assert.Equal(sharedSecret, recovered);
    }

    [Fact]
    public void Ml_kem_private_key_export_import_roundtrip()
    {
        using var keys = KemKeyPair.Generate();
        var publicBytes = keys.ExportPublicKey();
        using var restored = KemKeyPair.ImportPrivateKey(keys.ExportPrivateKey());
        var (ciphertext, sharedSecret) = KemKeyPair.Encapsulate(publicBytes);
        Assert.Equal(sharedSecret, restored.Decapsulate(ciphertext));
    }

    [Fact]
    public void Cryptographic_inventory()
    {
        var inventory = PqReadiness.Inventory;
        Assert.Contains(inventory, e => e.Algorithm == "HMAC-SHA256");
        Assert.Contains(inventory, e => e.Algorithm == "ML-DSA-65" && e.Library.Contains(".NET 10"));
        Assert.Contains(inventory, e => e.Algorithm == "ML-KEM-768");
    }
}
