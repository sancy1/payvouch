package dev.payvouch.providers;

import dev.payvouch.core.crypto.CryptoProvider;
import dev.payvouch.core.crypto.KeyVersion;
import dev.payvouch.core.crypto.ProtectedObject;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Cloud KMS / PKCS#11 crypto provider (PV-35). Delegates to a KmsClient.
 * Software keys are not for production secrets; this provider is for platform key services.
 */
public final class CloudKmsCryptoProvider implements CryptoProvider {
    private final KmsClient client;
    private final String keyId;
    private int activeVersion = 1;

    public CloudKmsCryptoProvider(KmsClient client, String keyId) {
        this.client = client;
        this.keyId = keyId;
    }

    @Override
    public String providerName() {
        return "cloud-kms";
    }

    @Override
    public CompletableFuture<CryptoProvider.SignatureResult> sign(byte[] data) {
        return client.sign(keyId, activeVersion, data)
                .thenApply(sig -> new CryptoProvider.SignatureResult(sig, keyId, activeVersion));
    }

    @Override
    public CompletableFuture<Boolean> verify(byte[] data, byte[] signature, String keyId, int keyVersion) {
        return client.verify(keyId, keyVersion, data, signature);
    }

    @Override
    public CompletableFuture<ProtectedObject> encrypt(byte[] data) {
        return client.encrypt(keyId, activeVersion, data)
                .thenApply(ct -> new ProtectedObject(ct, keyId, activeVersion));
    }

    @Override
    public CompletableFuture<byte[]> decrypt(ProtectedObject obj) {
        return client.decrypt(obj.id(), obj.keyVersion(), obj.data());
    }

    @Override
    public CompletableFuture<KeyVersion> rotate() {
        return client.rotate(keyId).thenApply(v -> {
            activeVersion++;
            return new KeyVersion(keyId, activeVersion, "ACTIVE");
        });
    }

    @Override
    public CompletableFuture<Void> revoke(String keyId, int keyVersion) {
        return client.revoke(keyId, keyVersion);
    }

    @Override
    public CompletableFuture<List<KeyVersion>> listKeys() {
        return client.listKeys(keyId);
    }
}
