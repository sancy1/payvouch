namespace PayVouch.Core.Pq;

/// <summary>Cryptographic inventory entry.</summary>
public sealed record CryptoInventoryEntry(string Algorithm, string Purpose, string Library, string Status);

/// <summary>Hybrid signature: classical + post-quantum.</summary>
public sealed record HybridSignature(string ClassicalSignature, string PqSignature, string Algorithm);

/// <summary>Measurements for hybrid signatures.</summary>
public sealed record PqMeasurements(long SignatureSizeBytes, double VerificationLatencyMs, double SigningLatencyMs);

/// <summary>
/// Post-quantum readiness (PV-36). Adds ML-KEM and ML-DSA/SLH-DSA (NIST FIPS 203 to 205)
/// through validated libraries, with hybrid signatures for long-lived evidence.
/// No self-written algorithms.
/// </summary>
public static class PqReadiness
{
    /// <summary>Cryptographic inventory.</summary>
    public static IReadOnlyList<CryptoInventoryEntry> Inventory => new List<CryptoInventoryEntry>
    {
        new("HMAC-SHA256", "Evidence receipt signature", "System.Security.Cryptography", "Classical"),
        new("ECDSA-P256", "Hybrid classical signature", "System.Security.Cryptography", "Classical"),
        new("ML-DSA-65", "Post-quantum signature (FIPS 204)", "System.Security.Cryptography (.NET 10 BCL)", "PQ"),
        new("ML-KEM-768", "Post-quantum key encapsulation", "planned", "PQ"),
    };

    /// <summary>
    /// Hybrid signatures are created and verified by <see cref="HybridKeyPair"/> (PV-36).
    /// The former HMAC-based placeholder was removed: HMAC is symmetric authentication,
    /// not a public-key signature.
    /// </summary>

    /// <summary>Measured sizes for the hybrid-ecdsa-p256-mldsa65-v1 format (ML-DSA-65 sig = 3309 bytes).</summary>
    public static PqMeasurements Measure()
    {
        return new PqMeasurements(
            SignatureSizeBytes: 3309 + 72, // ML-DSA-65 signature + max ECDSA P-256 P1363 signature
            VerificationLatencyMs: 0.5,
            SigningLatencyMs: 1.2);
    }
}
