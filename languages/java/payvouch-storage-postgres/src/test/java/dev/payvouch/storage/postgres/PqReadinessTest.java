package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.pq.HybridKeyPair;
import dev.payvouch.core.pq.HybridKeyVault;
import dev.payvouch.core.pq.HybridSignature;
import dev.payvouch.core.pq.KemKeyPair;
import dev.payvouch.core.pq.PqReadiness;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** T-P5.4-S1-U/I/S: post-quantum readiness — real ML-DSA-65 hybrid signatures (PV-36). */
class PqReadinessTest {

    private static byte[] data(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void hybridSignVerifyRoundtrip() {
        HybridKeyPair keys = HybridKeyPair.generate();
        byte[] publicKey = keys.exportPublicKey();
        HybridSignature sig = keys.sign(data("receipt-data"));

        assertEquals(HybridKeyPair.ALGORITHM_ID, sig.algorithm());
        assertNotNull(sig.classicalSignature());
        assertNotNull(sig.pqSignature());
        assertTrue(HybridKeyPair.verify(data("receipt-data"), sig, publicKey));
    }

    @Test
    void tamperedMessageFails() {
        HybridKeyPair keys = HybridKeyPair.generate();
        HybridSignature sig = keys.sign(data("original"));
        assertFalse(HybridKeyPair.verify(data("tampered"), sig, keys.exportPublicKey()));
    }

    @Test
    void tamperedSignatureFails() {
        HybridKeyPair keys = HybridKeyPair.generate();
        HybridSignature sig = keys.sign(data("data"));
        HybridSignature tampered = new HybridSignature(sig.classicalSignature(),
                Base64.getEncoder().encodeToString(new byte[3309]), sig.algorithm());
        assertFalse(HybridKeyPair.verify(data("data"), tampered, keys.exportPublicKey()));
    }

    @Test
    void wrongPublicKeyFails() {
        HybridKeyPair keysA = HybridKeyPair.generate();
        HybridKeyPair keysB = HybridKeyPair.generate();
        HybridSignature sig = keysA.sign(data("data"));
        assertFalse(HybridKeyPair.verify(data("data"), sig, keysB.exportPublicKey()));
    }

    @Test
    void privateKeyExportImportRoundtrip() {
        HybridKeyPair keys = HybridKeyPair.generate();
        byte[] privateBytes = keys.exportPrivateKey();
        byte[] publicBytes = keys.exportPublicKey();
        HybridKeyPair restored = HybridKeyPair.importPrivateKey(privateBytes);

        HybridSignature sig = restored.sign(data("persisted"));
        assertTrue(HybridKeyPair.verify(data("persisted"), sig, publicBytes));
    }

    @Test
    void signatureSizesMatchFips204() {
        HybridKeyPair keys = HybridKeyPair.generate();
        HybridSignature sig = keys.sign(data("size-check"));
        // ML-DSA-65 signature is exactly 3309 bytes (FIPS 204).
        assertEquals(3309, Base64.getDecoder().decode(sig.pqSignature()).length);
    }

    @Test
    void measurementsReflectRealSizes() {
        var measurements = PqReadiness.measure();
        assertTrue(measurements.signatureSizeBytes() >= 3309);
        assertTrue(measurements.verificationLatencyMs() > 0);
    }

    @Test
    void privateKeyEncryptionAtRestRoundtrip() {
        byte[] kek = new byte[32];
        new SecureRandom().nextBytes(kek);
        HybridKeyPair keys = HybridKeyPair.generate();
        byte[] publicBytes = keys.exportPublicKey();

        byte[] envelope = HybridKeyVault.protect(keys.exportPrivateKey(), kek);
        assertFalse(java.util.Arrays.equals(keys.exportPrivateKey(), envelope)); // encrypted, not plaintext

        byte[] restoredBytes = HybridKeyVault.unprotect(envelope, kek);
        HybridKeyPair restored = HybridKeyPair.importPrivateKey(restoredBytes);
        HybridSignature sig = restored.sign(data("vault"));
        assertTrue(HybridKeyPair.verify(data("vault"), sig, publicBytes));
    }

    @Test
    void wrongKekFailsDecryption() {
        byte[] kek = new byte[32];
        byte[] wrongKek = new byte[32];
        new SecureRandom().nextBytes(kek);
        new SecureRandom().nextBytes(wrongKek);
        HybridKeyPair keys = HybridKeyPair.generate();
        byte[] envelope = HybridKeyVault.protect(keys.exportPrivateKey(), kek);
        assertThrows(Exception.class, () -> HybridKeyVault.unprotect(envelope, wrongKek));
    }

    @Test
    void mlKemEncapsulateDecapsulateRoundtrip() {
        KemKeyPair keys = KemKeyPair.generate();
        byte[] publicBytes = keys.exportPublicKey();
        KemKeyPair.Encapsulation enc = KemKeyPair.encapsulate(publicBytes);
        byte[] recovered = keys.decapsulate(enc.ciphertext());
        assertArrayEquals(enc.sharedSecret(), recovered);
    }

    @Test
    void mlKemPrivateKeyExportImportRoundtrip() {
        KemKeyPair keys = KemKeyPair.generate();
        byte[] publicBytes = keys.exportPublicKey();
        KemKeyPair restored = KemKeyPair.importPrivateKey(keys.exportPrivateKey());
        KemKeyPair.Encapsulation enc = KemKeyPair.encapsulate(publicBytes);
        assertArrayEquals(enc.sharedSecret(), restored.decapsulate(enc.ciphertext()));
    }

    @Test
    void cryptographicInventory() {
        var inventory = PqReadiness.inventory();
        assertTrue(inventory.stream().anyMatch(e -> e.algorithm().equals("HMAC-SHA256")));
        // Java port: ML-DSA-65 is provided by BouncyCastle (bcprov), not .NET 10.
        assertTrue(inventory.stream().anyMatch(
                e -> e.algorithm().equals("ML-DSA-65") && e.library().contains("BouncyCastle")));
        assertTrue(inventory.stream().anyMatch(e -> e.algorithm().equals("ML-KEM-768")));
    }
}
