package dev.payvouch.providers;

import dev.payvouch.core.crypto.CryptoProvider;
import dev.payvouch.core.crypto.KeyVersion;
import dev.payvouch.core.crypto.ProtectedObject;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Software crypto provider for TESTS ONLY. Not for production secrets (constraint).
 * Uses established JCA primitives (RSA-PSS, AES-GCM). No new primitives.
 */
public final class SoftwareCryptoProvider implements CryptoProvider {
    private final String keyId;
    private final Map<Integer, PrivateKey> signingKeys = new HashMap<>();
    private final Map<Integer, PublicKey> verifyKeys = new HashMap<>();
    private final Map<Integer, byte[]> encryptionKeys = new HashMap<>();
    private int activeVersion = 1;
    private final Map<Integer, String> states = new HashMap<>();
    private final SecureRandom random = new SecureRandom();

    public SoftwareCryptoProvider(String keyId) {
        this.keyId = keyId;
        generateKeyPair(1);
        encryptionKeys.put(1, randomBytes(32));
        states.put(1, "ACTIVE");
    }

    public SoftwareCryptoProvider() {
        this("test-key");
    }

    @Override
    public String providerName() {
        return "software-test";
    }

    private void generateKeyPair(int version) {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            KeyPair pair = gen.generateKeyPair();
            signingKeys.put(version, pair.getPrivate());
            verifyKeys.put(version, pair.getPublic());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private byte[] randomBytes(int n) {
        byte[] b = new byte[n];
        random.nextBytes(b);
        return b;
    }

    @Override
    public CompletableFuture<CryptoProvider.SignatureResult> sign(byte[] data) {
        ensureActive(activeVersion);
        try {
            Signature sig = Signature.getInstance("RSASSA-PSS");
            sig.setParameter(new java.security.spec.PSSParameterSpec("SHA-256", "MGF1",
                    java.security.spec.MGF1ParameterSpec.SHA256, 32, 1));
            sig.initSign(signingKeys.get(activeVersion));
            sig.update(data);
            byte[] signature = sig.sign();
            return CompletableFuture.completedFuture(
                    new CryptoProvider.SignatureResult(signature, keyId, activeVersion));
        } catch (GeneralSecurityException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    @Override
    public CompletableFuture<Boolean> verify(byte[] data, byte[] signature, String keyId, int keyVersion) {
        if (!keyId.equals(this.keyId) || !verifyKeys.containsKey(keyVersion)
                || "REVOKED".equals(states.get(keyVersion)))
            return CompletableFuture.completedFuture(false);
        try {
            Signature sig = Signature.getInstance("RSASSA-PSS");
            sig.setParameter(new java.security.spec.PSSParameterSpec("SHA-256", "MGF1",
                    java.security.spec.MGF1ParameterSpec.SHA256, 32, 1));
            sig.initVerify(verifyKeys.get(keyVersion));
            sig.update(data);
            return CompletableFuture.completedFuture(sig.verify(signature));
        } catch (GeneralSecurityException e) {
            return CompletableFuture.completedFuture(false);
        }
    }

    @Override
    public CompletableFuture<ProtectedObject> encrypt(byte[] data) {
        ensureActive(activeVersion);
        try {
            byte[] key = encryptionKeys.get(activeVersion);
            byte[] nonce = randomBytes(12);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, nonce));
            byte[] ciphertext = cipher.doFinal(data);
            byte[] tag = java.util.Arrays.copyOfRange(ciphertext, ciphertext.length - 16, ciphertext.length);
            byte[] body = java.util.Arrays.copyOfRange(ciphertext, 0, ciphertext.length - 16);
            // Format: nonce || tag || ciphertext
            byte[] result = new byte[12 + 16 + body.length];
            System.arraycopy(nonce, 0, result, 0, 12);
            System.arraycopy(tag, 0, result, 12, 16);
            System.arraycopy(body, 0, result, 28, body.length);
            return CompletableFuture.completedFuture(new ProtectedObject(result, keyId, activeVersion));
        } catch (GeneralSecurityException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    @Override
    public CompletableFuture<byte[]> decrypt(ProtectedObject obj) {
        if (!obj.id().equals(keyId) || !encryptionKeys.containsKey(obj.keyVersion())
                || "REVOKED".equals(states.get(obj.keyVersion())))
            return CompletableFuture.completedFuture(null);
        byte[] data = obj.data();
        if (data.length < 28) return CompletableFuture.completedFuture(null);
        try {
            byte[] nonce = java.util.Arrays.copyOfRange(data, 0, 12);
            byte[] tag = java.util.Arrays.copyOfRange(data, 12, 28);
            byte[] ciphertext = java.util.Arrays.copyOfRange(data, 28, data.length);
            // Reassemble ciphertext || tag for JCA
            byte[] ctWithTag = new byte[ciphertext.length + 16];
            System.arraycopy(ciphertext, 0, ctWithTag, 0, ciphertext.length);
            System.arraycopy(tag, 0, ctWithTag, ciphertext.length, 16);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(encryptionKeys.get(obj.keyVersion()), "AES"),
                    new GCMParameterSpec(128, nonce));
            return CompletableFuture.completedFuture(cipher.doFinal(ctWithTag));
        } catch (GeneralSecurityException e) {
            return CompletableFuture.completedFuture(null);
        }
    }

    @Override
    public CompletableFuture<KeyVersion> rotate() {
        int newVersion = activeVersion + 1;
        generateKeyPair(newVersion);
        encryptionKeys.put(newVersion, randomBytes(32));
        states.put(activeVersion, "RETIRED");
        states.put(newVersion, "ACTIVE");
        activeVersion = newVersion;
        return CompletableFuture.completedFuture(new KeyVersion(keyId, newVersion, "ACTIVE"));
    }

    @Override
    public CompletableFuture<Void> revoke(String keyId, int keyVersion) {
        if (keyId.equals(this.keyId) && states.containsKey(keyVersion))
            states.put(keyVersion, "REVOKED");
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletableFuture<List<KeyVersion>> listKeys() {
        List<KeyVersion> list = new ArrayList<>();
        for (Map.Entry<Integer, String> e : states.entrySet())
            list.add(new KeyVersion(keyId, e.getKey(), e.getValue()));
        return CompletableFuture.completedFuture(list);
    }

    private void ensureActive(int version) {
        if (!"ACTIVE".equals(states.get(version)))
            throw new IllegalStateException("key version " + version + " is not active");
    }
}
