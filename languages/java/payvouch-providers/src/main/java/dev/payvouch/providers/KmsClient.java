package dev.payvouch.providers;

import dev.payvouch.core.crypto.KeyVersion;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Minimal KMS client abstraction. Real implementations need credentials. */
public interface KmsClient {
    CompletableFuture<byte[]> sign(String keyId, int version, byte[] data);
    CompletableFuture<Boolean> verify(String keyId, int version, byte[] data, byte[] signature);
    CompletableFuture<byte[]> encrypt(String keyId, int version, byte[] data);
    CompletableFuture<byte[]> decrypt(String keyId, int version, byte[] data);
    CompletableFuture<Void> rotate(String keyId);
    CompletableFuture<Void> revoke(String keyId, int version);
    CompletableFuture<List<KeyVersion>> listKeys(String keyId);
}
