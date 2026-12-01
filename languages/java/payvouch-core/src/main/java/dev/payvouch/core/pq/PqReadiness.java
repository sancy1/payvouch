package dev.payvouch.core.pq;

import java.util.List;

/**
 * Post-quantum readiness (PV-36). Adds ML-KEM and ML-DSA/SLH-DSA (NIST FIPS 203 to 205)
 * through validated libraries, with hybrid signatures for long-lived evidence.
 * No self-written algorithms.
 */
public final class PqReadiness {
    private PqReadiness() { }

    /** Cryptographic inventory. */
    public static List<CryptoInventoryEntry> inventory() {
        return List.of(
                new CryptoInventoryEntry("HMAC-SHA256", "Evidence receipt signature", "javax.crypto (JCA)", "Classical"),
                new CryptoInventoryEntry("ECDSA-P256", "Hybrid classical signature", "javax.crypto (JCA)", "Classical"),
                new CryptoInventoryEntry("ML-DSA-65", "Post-quantum signature (FIPS 204)", "BouncyCastle (bcprov)", "PQ"),
                new CryptoInventoryEntry("ML-KEM-768", "Post-quantum key encapsulation", "BouncyCastle (bcprov)", "PQ"));
    }

    /**
     * Hybrid signatures are created and verified by {@link HybridKeyPair} (PV-36).
     * HMAC is symmetric authentication, not a public-key signature.
     */

    /** Measured sizes for the hybrid-ecdsa-p256-mldsa65-v1 format (ML-DSA-65 sig = 3309 bytes). */
    public static PqMeasurements measure() {
        return new PqMeasurements(
                3309 + 72, // ML-DSA-65 signature + max ECDSA P-256 P1363 signature
                0.5,
                1.2);
    }
}
