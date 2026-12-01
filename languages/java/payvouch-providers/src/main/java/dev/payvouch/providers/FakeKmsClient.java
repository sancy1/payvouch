package dev.payvouch.providers;

import dev.payvouch.core.crypto.KeyVersion;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Fake KMS client for tests. Simulates outage. Its "signatures" are reversible bytes —
 * NEVER use in production. Construction is refused when PAYVOUCH_ENVIRONMENT=production.
 */
public final class FakeKmsClient implements KmsClient {
    private volatile boolean outage;
    private int version = 1;

    public FakeKmsClient() {
        String env = System.getenv("PAYVOUCH_ENVIRONMENT");
        if (env != null && env.equalsIgnoreCase("production"))
            throw new IllegalStateException(
                    "FakeKmsClient is test-only and must not be used in production.");
    }

    public void setOutage(boolean outage) { this.outage = outage; }

    private void ensureUp() {
        if (outage) throw new IllegalStateException("KMS unavailable");
    }

    private static byte[] reverse(byte[] data) {
        byte[] out = new byte[data.length];
        for (int i = 0; i < data.length; i++) out[i] = data[data.length - 1 - i];
        return out;
    }

    private static boolean sequenceEqual(byte[] a, byte[] b) {
        return java.util.Arrays.equals(a, b);
    }

    @Override
    public CompletableFuture<byte[]> sign(String keyId, int version, byte[] data) {
        ensureUp();
        // Fake: return data reversed as "signature".
        return CompletableFuture.completedFuture(reverse(data));
    }

    @Override
    public CompletableFuture<Boolean> verify(String keyId, int version, byte[] data, byte[] signature) {
        ensureUp();
        return CompletableFuture.completedFuture(sequenceEqual(signature, reverse(data)));
    }

    @Override
    public CompletableFuture<byte[]> encrypt(String keyId, int version, byte[] data) {
        ensureUp();
        return CompletableFuture.completedFuture(reverse(data));
    }

    @Override
    public CompletableFuture<byte[]> decrypt(String keyId, int version, byte[] data) {
        ensureUp();
        return CompletableFuture.completedFuture(reverse(data));
    }

    @Override
    public CompletableFuture<Void> rotate(String keyId) {
        ensureUp();
        version++;
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<Void> revoke(String keyId, int version) {
        ensureUp();
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<List<KeyVersion>> listKeys(String keyId) {
        ensureUp();
        return CompletableFuture.completedFuture(List.of(new KeyVersion(keyId, version, "ACTIVE")));
    }
}
