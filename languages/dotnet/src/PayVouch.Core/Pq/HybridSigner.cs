using System.Security.Cryptography;

namespace PayVouch.Core.Pq;

/// <summary>
/// PV-36: real hybrid signature — ECDSA P-256 (classical) + ML-DSA-65 (NIST FIPS 204,
/// .NET 10 BCL System.Security.Cryptography.MLDsa). Both signatures must verify.
/// No HMAC placeholder: this is asymmetric public-key verification.
/// Algorithm identifier: hybrid-ecdsa-p256-mldsa65-v1.
/// </summary>
public sealed class HybridKeyPair : IDisposable
{
    public const string AlgorithmId = "hybrid-ecdsa-p256-mldsa65-v1";
    private const byte PublicKeyVersion = 1;

    private readonly ECDsa _classical;
    private readonly MLDsa _pq;

    private HybridKeyPair(ECDsa classical, MLDsa pq)
    {
        _classical = classical;
        _pq = pq;
    }

    /// <summary>Generates a fresh hybrid key pair (ECDSA P-256 + ML-DSA-65).</summary>
    public static HybridKeyPair Generate()
    {
        var classical = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var pq = MLDsa.GenerateKey(MLDsaAlgorithm.MLDsa65);
        return new HybridKeyPair(classical, pq);
    }

    /// <summary>
    /// Versioned public key encoding: [version=1][u16 classicalSpkiLen][classicalSpki][mlDsaPublicKey].
    /// </summary>
    public byte[] ExportPublicKey()
    {
        var classicalSpki = _classical.ExportSubjectPublicKeyInfo();
        var pqPublic = _pq.ExportMLDsaPublicKey();
        var result = new byte[1 + 2 + classicalSpki.Length + pqPublic.Length];
        result[0] = PublicKeyVersion;
        result[1] = (byte)((classicalSpki.Length >> 8) & 0xFF);
        result[2] = (byte)(classicalSpki.Length & 0xFF);
        classicalSpki.CopyTo(result, 3);
        pqPublic.CopyTo(result, 3 + classicalSpki.Length);
        return result;
    }

    /// <summary>
    /// Versioned private key encoding for persistence. The caller MUST protect the returned
    /// bytes (encrypted store / KMS); this method does not encrypt.
    /// </summary>
    public byte[] ExportPrivateKey()
    {
        var classicalPkcs8 = _classical.ExportPkcs8PrivateKey();
        var pqPrivate = _pq.ExportMLDsaPrivateKey();
        var result = new byte[1 + 2 + classicalPkcs8.Length + 2 + pqPrivate.Length];
        result[0] = PublicKeyVersion;
        result[1] = (byte)((classicalPkcs8.Length >> 8) & 0xFF);
        result[2] = (byte)(classicalPkcs8.Length & 0xFF);
        classicalPkcs8.CopyTo(result, 3);
        var pqLenOffset = 3 + classicalPkcs8.Length;
        result[pqLenOffset] = (byte)((pqPrivate.Length >> 8) & 0xFF);
        result[pqLenOffset + 1] = (byte)(pqPrivate.Length & 0xFF);
        pqPrivate.CopyTo(result, pqLenOffset + 2);
        return result;
    }

    /// <summary>Reconstructs a key pair from ExportPrivateKey bytes.</summary>
    public static HybridKeyPair ImportPrivateKey(byte[] privateKeyBytes)
    {
        if (privateKeyBytes is null || privateKeyBytes.Length < 5 || privateKeyBytes[0] != PublicKeyVersion)
            throw new CryptographicException("Unsupported hybrid private key format.");
        var classicalLen = (privateKeyBytes[1] << 8) | privateKeyBytes[2];
        var pqLenOffset = 3 + classicalLen;
        // Bounds-check every length field before indexing; malformed input must not
        // cause IndexOutOfRange (caller-supplied bytes are untrusted).
        if (classicalLen <= 0 || pqLenOffset + 2 > privateKeyBytes.Length)
            throw new CryptographicException("Truncated hybrid private key: classical section out of range.");
        var classicalPkcs8 = privateKeyBytes.AsSpan(3, classicalLen).ToArray();
        var pqLen = (privateKeyBytes[pqLenOffset] << 8) | privateKeyBytes[pqLenOffset + 1];
        if (pqLen <= 0 || pqLenOffset + 2 + pqLen > privateKeyBytes.Length)
            throw new CryptographicException("Truncated hybrid private key: PQ section out of range.");
        var pqPrivate = privateKeyBytes.AsSpan(pqLenOffset + 2, pqLen).ToArray();
        var classical = ECDsa.Create();
        classical.ImportPkcs8PrivateKey(classicalPkcs8, out _);
        var pq = MLDsa.ImportMLDsaPrivateKey(MLDsaAlgorithm.MLDsa65, pqPrivate);
        return new HybridKeyPair(classical, pq);
    }

    /// <summary>Signs data with both algorithms. Returns the hybrid signature (base64 parts).</summary>
    public HybridSignature Sign(ReadOnlySpan<byte> data)
    {
        var classicalSig = _classical.SignData(data, HashAlgorithmName.SHA256, DSASignatureFormat.IeeeP1363FixedFieldConcatenation);
        var pqSig = _pq.SignData(data.ToArray());
        return new HybridSignature(
            Convert.ToBase64String(classicalSig),
            Convert.ToBase64String(pqSig),
            AlgorithmId);
    }

    /// <summary>Verifies both signatures against the versioned public key. Both must pass.</summary>
    public static bool Verify(ReadOnlySpan<byte> data, HybridSignature signature, byte[] publicKeyBytes)
    {
        if (signature.Algorithm != AlgorithmId) return false;
        if (!TryParsePublicKey(publicKeyBytes, out var classicalSpki, out var pqPublic)) return false;

        byte[] classicalSig, pqSig;
        try
        {
            classicalSig = Convert.FromBase64String(signature.ClassicalSignature);
            pqSig = Convert.FromBase64String(signature.PqSignature);
        }
        catch (FormatException) { return false; }

        using var classical = ECDsa.Create();
        classical.ImportSubjectPublicKeyInfo(classicalSpki, out _);
        var pq = MLDsa.ImportMLDsaPublicKey(MLDsaAlgorithm.MLDsa65, pqPublic);

        var classicalOk = classical.VerifyData(data, classicalSig, HashAlgorithmName.SHA256, DSASignatureFormat.IeeeP1363FixedFieldConcatenation);
        var pqOk = pq.VerifyData(data.ToArray(), pqSig);
        return classicalOk && pqOk;
    }

    private static bool TryParsePublicKey(byte[] bytes, out byte[] classicalSpki, out byte[] pqPublic)
    {
        classicalSpki = [];
        pqPublic = [];
        if (bytes.Length < 3 || bytes[0] != PublicKeyVersion) return false;
        var classicalLen = (bytes[1] << 8) | bytes[2];
        if (bytes.Length < 3 + classicalLen) return false;
        classicalSpki = bytes.AsSpan(3, classicalLen).ToArray();
        pqPublic = bytes.AsSpan(3 + classicalLen).ToArray();
        return pqPublic.Length > 0;
    }

    public void Dispose()
    {
        _classical.Dispose();
        _pq.Dispose();
    }
}
