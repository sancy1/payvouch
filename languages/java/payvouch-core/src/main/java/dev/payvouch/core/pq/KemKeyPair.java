package dev.payvouch.core.pq;

import java.lang.reflect.Method;
import java.security.SecureRandom;
import java.util.Arrays;
import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyGenerationParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMKeyPairGenerator;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPrivateKeyParameters;
import org.bouncycastle.pqc.crypto.mlkem.MLKEMPublicKeyParameters;

/**
 * PV-36: ML-KEM-768 (NIST FIPS 203) key encapsulation via BouncyCastle.
 * Used for post-quantum key agreement; not a signature algorithm.
 *
 * Note: in bcprov 1.80.2 the low-level MLKEMEngine is package-private, so
 * encapsulation goes through it reflectively. Upgrade to a BC release with a
 * public KEM engine API and drop the reflection.
 */
public final class KemKeyPair {
    public static final String ALGORITHM_ID = "ml-kem-768-v1";
    private static final byte KEY_VERSION = 1;
    private static final int RAND_BYTES = 32;

    private final MLKEMPrivateKeyParameters privateKey;
    private final MLKEMPublicKeyParameters publicKey;

    private KemKeyPair(MLKEMPrivateKeyParameters privateKey, MLKEMPublicKeyParameters publicKey) {
        this.privateKey = privateKey;
        this.publicKey = publicKey;
    }

    public static KemKeyPair generate() {
        MLKEMKeyPairGenerator gen = new MLKEMKeyPairGenerator();
        gen.init(new MLKEMKeyGenerationParameters(new SecureRandom(), MLKEMParameters.ml_kem_768));
        AsymmetricCipherKeyPair kp = gen.generateKeyPair();
        return new KemKeyPair((MLKEMPrivateKeyParameters) kp.getPrivate(),
                (MLKEMPublicKeyParameters) kp.getPublic());
    }

    /** Versioned public key: [version=1][encodedPublicKey]. */
    public byte[] exportPublicKey() {
        byte[] spki = publicKey.getEncoded();
        byte[] result = new byte[1 + spki.length];
        result[0] = KEY_VERSION;
        System.arraycopy(spki, 0, result, 1, spki.length);
        return result;
    }

    /** Versioned private key. Caller MUST protect the bytes. */
    public byte[] exportPrivateKey() {
        byte[] pkcs8 = privateKey.getEncoded();
        byte[] result = new byte[1 + pkcs8.length];
        result[0] = KEY_VERSION;
        System.arraycopy(pkcs8, 0, result, 1, pkcs8.length);
        return result;
    }

    public static KemKeyPair importPrivateKey(byte[] privateKeyBytes) {
        if (privateKeyBytes.length < 2 || privateKeyBytes[0] != KEY_VERSION)
            throw new IllegalArgumentException("Unsupported ML-KEM private key format.");
        byte[] encoded = Arrays.copyOfRange(privateKeyBytes, 1, privateKeyBytes.length);
        MLKEMPrivateKeyParameters priv = new MLKEMPrivateKeyParameters(MLKEMParameters.ml_kem_768, encoded);
        return new KemKeyPair(priv, priv.getPublicKeyParameters());
    }

    /** Encapsulates to the given public key. Returns (ciphertext, sharedSecret). */
    public static Encapsulation encapsulate(byte[] publicKeyBytes) {
        if (publicKeyBytes.length < 2 || publicKeyBytes[0] != KEY_VERSION)
            throw new IllegalArgumentException("Unsupported ML-KEM public key format.");
        byte[] encoded = Arrays.copyOfRange(publicKeyBytes, 1, publicKeyBytes.length);
        try {
            Object engine = MLKEMParameters.ml_kem_768.getEngine();
            Method kemEncrypt = engine.getClass().getMethod("kemEncrypt",
                    byte[].class, byte[].class);
            kemEncrypt.setAccessible(true);
            byte[] rand = new byte[RAND_BYTES];
            new SecureRandom().nextBytes(rand);
            // kemEncrypt(publicKey, message) returns {sharedSecret, ciphertext}.
            byte[][] result = (byte[][]) kemEncrypt.invoke(engine, encoded, rand);
            return new Encapsulation(result[1], result[0]);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("ML-KEM encapsulation failed", e);
        }
    }

    /** Decapsulates a ciphertext with this private key. */
    public byte[] decapsulate(byte[] ciphertext) {
        try {
            Object engine = MLKEMParameters.ml_kem_768.getEngine();
            Method kemDecrypt = engine.getClass().getMethod("kemDecrypt",
                    byte[].class, byte[].class);
            kemDecrypt.setAccessible(true);
            return (byte[]) kemDecrypt.invoke(engine, privateKey.getEncoded(), ciphertext);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("ML-KEM decapsulation failed", e);
        }
    }

    public record Encapsulation(byte[] ciphertext, byte[] sharedSecret) { }
}
