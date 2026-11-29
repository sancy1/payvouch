using System.Security.Cryptography;

// NOTE: .NET 10 BCL ML-KEM APIs are marked evaluation-only (SYSLIB5006) and may change.
// This wrapper isolates that risk; production use requires re-validation when the API stabilizes.
#pragma warning disable SYSLIB5006

namespace PayVouch.Core.Pq;

/// <summary>
/// PV-36: ML-KEM-768 (NIST FIPS 203) key encapsulation via .NET 10 BCL.
/// Used for post-quantum key agreement; not a signature algorithm.
/// </summary>
public sealed class KemKeyPair : IDisposable
{
    public const string AlgorithmId = "ml-kem-768-v1";
    private const byte KeyVersion = 1;

    private readonly MLKem _kem;

    private KemKeyPair(MLKem kem) => _kem = kem;

    public static KemKeyPair Generate()
    {
        var kem = MLKem.GenerateKey(MLKemAlgorithm.MLKem768);
        return new KemKeyPair(kem);
    }

    /// <summary>Versioned public key: [version=1][subjectPublicKeyInfo].</summary>
    public byte[] ExportPublicKey()
    {
        var spki = _kem.ExportSubjectPublicKeyInfo();
        var result = new byte[1 + spki.Length];
        result[0] = KeyVersion;
        spki.CopyTo(result, 1);
        return result;
    }

    /// <summary>Versioned private key (PKCS8). Caller MUST protect the bytes.</summary>
    public byte[] ExportPrivateKey()
    {
        var pkcs8 = _kem.ExportPkcs8PrivateKey();
        var result = new byte[1 + pkcs8.Length];
        result[0] = KeyVersion;
        pkcs8.CopyTo(result, 1);
        return result;
    }

    public static KemKeyPair ImportPrivateKey(byte[] privateKeyBytes)
    {
        if (privateKeyBytes.Length < 2 || privateKeyBytes[0] != KeyVersion)
            throw new CryptographicException("Unsupported ML-KEM private key format.");
        var pkcs8 = privateKeyBytes.AsSpan(1).ToArray();
        return new KemKeyPair(MLKem.ImportPkcs8PrivateKey(pkcs8));
    }

    /// <summary>Encapsulates to the given public key. Returns (ciphertext, sharedSecret).</summary>
    public static (byte[] Ciphertext, byte[] SharedSecret) Encapsulate(byte[] publicKeyBytes)
    {
        if (publicKeyBytes.Length < 2 || publicKeyBytes[0] != KeyVersion)
            throw new CryptographicException("Unsupported ML-KEM public key format.");
        var spki = publicKeyBytes.AsSpan(1).ToArray();
        using var kem = MLKem.ImportSubjectPublicKeyInfo(spki);
        byte[] ciphertext, sharedSecret;
        kem.Encapsulate(out ciphertext, out sharedSecret);
        return (ciphertext, sharedSecret);
    }

    /// <summary>Decapsulates a ciphertext with this private key.</summary>
    public byte[] Decapsulate(byte[] ciphertext)
    {
        var sharedSecret = _kem.Decapsulate(ciphertext);
        return sharedSecret;
    }

    public void Dispose() => _kem.Dispose();
}
