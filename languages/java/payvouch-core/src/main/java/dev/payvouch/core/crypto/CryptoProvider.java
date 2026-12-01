package dev.payvouch.core.crypto;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Crypto provider interface (PV-35). One interface for signing, verifying,
 * encryption and key lifecycle, backed by platform libraries, cloud key services
 * or hardware security modules. No new primitives or protocols.
 */
public interface CryptoProvider {
    String providerName();

    /** Signs data with the active key version. Returns signature + key version. */
    CompletableFuture<SignatureResult> sign(byte[] data);

    /** Verifies a signature against a specific key version. */
    CompletableFuture<Boolean> verify(byte[] data, byte[] signature, String keyId, int keyVersion);

    /** Encrypts data. Returns ciphertext + key version. */
    CompletableFuture<ProtectedObject> encrypt(byte[] data);

    /** Decrypts data with the key version recorded on the object. */
    CompletableFuture<byte[]> decrypt(ProtectedObject obj);

    /** Rotates to a new key version. Old versions remain verifiable until revoked. */
    CompletableFuture<KeyVersion> rotate();

    /** Revokes a key version. Revoked keys cannot sign or decrypt. */
    CompletableFuture<Void> revoke(String keyId, int keyVersion);

    /** Lists key versions and their states. */
    CompletableFuture<List<KeyVersion>> listKeys();

    /** Signature + key version result. */
    record SignatureResult(byte[] signature, String keyId, int keyVersion) { }
}
