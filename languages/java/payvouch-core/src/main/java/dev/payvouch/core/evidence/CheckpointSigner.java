package dev.payvouch.core.evidence;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Signs checkpoints with RSA-PSS (established algorithm, JCA only). The private key
 * must not be readable by the runtime database role; it is held by the application.
 */
public final class CheckpointSigner {
    private final PrivateKey privateKey;
    private final String keyId;

    public CheckpointSigner(PrivateKey privateKey, String keyId) {
        this.privateKey = privateKey;
        this.keyId = keyId;
    }

    /** Creates a signer from PKCS8 private key bytes. */
    public static CheckpointSigner fromPkcs8(byte[] pkcs8, String keyId) {
        try {
            PrivateKey key = KeyFactory.getInstance("RSA")
                    .generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
            return new CheckpointSigner(key, keyId);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Generates a test key pair; returns the signer and exposes the public key. */
    public static CheckpointSigner createTestKey(PublicKey[] publicKeyOut, String keyId) {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048, new SecureRandom());
            java.security.KeyPair kp = kpg.generateKeyPair();
            publicKeyOut[0] = kp.getPublic();
            return new CheckpointSigner(kp.getPrivate(), keyId);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public Checkpoint sign(UUID tenantId, long seq, String headHash, Instant signedAt) {
        Checkpoint draft = new Checkpoint(tenantId, seq, headHash, signedAt, keyId, "");
        byte[] data = draft.canonical().getBytes(StandardCharsets.UTF_8);
        try {
            Signature sig = Signature.getInstance("RSASSA-PSS");
            sig.setParameter(new java.security.spec.PSSParameterSpec("SHA-256", "MGF1",
                    java.security.spec.MGF1ParameterSpec.SHA256, 32, 1));
            sig.initSign(privateKey);
            sig.update(data);
            byte[] signature = sig.sign();
            return new Checkpoint(tenantId, seq, headHash, signedAt, keyId,
                    HexFormat.of().formatHex(signature));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean verify(Checkpoint checkpoint, PublicKey publicKey) {
        byte[] data = checkpoint.canonical().getBytes(StandardCharsets.UTF_8);
        byte[] signature;
        try {
            signature = HexFormat.of().parseHex(checkpoint.signature());
        } catch (IllegalArgumentException e) {
            return false;
        }
        try {
            Signature sig = Signature.getInstance("RSASSA-PSS");
            sig.setParameter(new java.security.spec.PSSParameterSpec("SHA-256", "MGF1",
                    java.security.spec.MGF1ParameterSpec.SHA256, 32, 1));
            sig.initVerify(publicKey);
            sig.update(data);
            return sig.verify(signature);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }
}
