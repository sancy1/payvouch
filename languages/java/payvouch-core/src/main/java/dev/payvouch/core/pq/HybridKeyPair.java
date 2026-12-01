package dev.payvouch.core.pq;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;
import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAKeyGenerationParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAKeyPairGenerator;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPrivateKeyParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPublicKeyParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSASigner;

/**
 * PV-36: real hybrid signature — ECDSA P-256 (classical) + ML-DSA-65 (NIST FIPS 204,
 * BouncyCastle). Both signatures must verify.
 * No HMAC placeholder: this is asymmetric public-key verification.
 * Algorithm identifier: hybrid-ecdsa-p256-mldsa65-v1.
 */
public final class HybridKeyPair {
    public static final String ALGORITHM_ID = "hybrid-ecdsa-p256-mldsa65-v1";
    private static final byte PUBLIC_KEY_VERSION = 1;

    private final PrivateKey classicalPrivate;
    private final PublicKey classicalPublic;
    private final MLDSAPrivateKeyParameters pqPrivate;
    private final MLDSAPublicKeyParameters pqPublic;

    private HybridKeyPair(PrivateKey classicalPrivate, PublicKey classicalPublic,
                          MLDSAPrivateKeyParameters pqPrivate, MLDSAPublicKeyParameters pqPublic) {
        this.classicalPrivate = classicalPrivate;
        this.classicalPublic = classicalPublic;
        this.pqPrivate = pqPrivate;
        this.pqPublic = pqPublic;
    }

    /** Generates a fresh hybrid key pair (ECDSA P-256 + ML-DSA-65). */
    public static HybridKeyPair generate() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
            kpg.initialize(new java.security.spec.ECGenParameterSpec("secp256r1"), new SecureRandom());
            java.security.KeyPair kp = kpg.generateKeyPair();

            MLDSAKeyPairGenerator pqGen = new MLDSAKeyPairGenerator();
            pqGen.init(new MLDSAKeyGenerationParameters(new SecureRandom(), MLDSAParameters.ml_dsa_65));
            AsymmetricCipherKeyPair pqKp = pqGen.generateKeyPair();
            return new HybridKeyPair(kp.getPrivate(), kp.getPublic(),
                    (MLDSAPrivateKeyParameters) pqKp.getPrivate(),
                    (MLDSAPublicKeyParameters) pqKp.getPublic());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Versioned public key encoding: [version=1][u16 classicalSpkiLen][classicalSpki][mlDsaPublicKey].
     */
    public byte[] exportPublicKey() {
        byte[] classicalSpki = classicalPublic.getEncoded(); // X.509 SubjectPublicKeyInfo
        byte[] pqPubBytes = pqPublic.getEncoded();
        byte[] result = new byte[1 + 2 + classicalSpki.length + pqPubBytes.length];
        result[0] = PUBLIC_KEY_VERSION;
        result[1] = (byte) ((classicalSpki.length >> 8) & 0xFF);
        result[2] = (byte) (classicalSpki.length & 0xFF);
        System.arraycopy(classicalSpki, 0, result, 3, classicalSpki.length);
        System.arraycopy(pqPubBytes, 0, result, 3 + classicalSpki.length, pqPubBytes.length);
        return result;
    }

    /**
     * Versioned private key encoding for persistence. The caller MUST protect the returned
     * bytes (encrypted store / KMS); this method does not encrypt.
     */
    public byte[] exportPrivateKey() {
        byte[] classicalPkcs8 = classicalPrivate.getEncoded(); // PKCS8
        byte[] pqPrivBytes = pqPrivate.getEncoded();
        byte[] result = new byte[1 + 2 + classicalPkcs8.length + 2 + pqPrivBytes.length];
        result[0] = PUBLIC_KEY_VERSION;
        result[1] = (byte) ((classicalPkcs8.length >> 8) & 0xFF);
        result[2] = (byte) (classicalPkcs8.length & 0xFF);
        System.arraycopy(classicalPkcs8, 0, result, 3, classicalPkcs8.length);
        int pqLenOffset = 3 + classicalPkcs8.length;
        result[pqLenOffset] = (byte) ((pqPrivBytes.length >> 8) & 0xFF);
        result[pqLenOffset + 1] = (byte) (pqPrivBytes.length & 0xFF);
        System.arraycopy(pqPrivBytes, 0, result, pqLenOffset + 2, pqPrivBytes.length);
        return result;
    }

    /** Reconstructs a key pair from exportPrivateKey bytes. */
    public static HybridKeyPair importPrivateKey(byte[] privateKeyBytes) {
        if (privateKeyBytes.length < 5 || privateKeyBytes[0] != PUBLIC_KEY_VERSION)
            throw new IllegalArgumentException("Unsupported hybrid private key format.");
        int classicalLen = ((privateKeyBytes[1] & 0xFF) << 8) | (privateKeyBytes[2] & 0xFF);
        byte[] classicalPkcs8 = Arrays.copyOfRange(privateKeyBytes, 3, 3 + classicalLen);
        int pqLenOffset = 3 + classicalLen;
        int pqLen = ((privateKeyBytes[pqLenOffset] & 0xFF) << 8) | (privateKeyBytes[pqLenOffset + 1] & 0xFF);
        byte[] pqPrivBytes = Arrays.copyOfRange(privateKeyBytes, pqLenOffset + 2, pqLenOffset + 2 + pqLen);
        try {
            KeyFactory kf = KeyFactory.getInstance("EC");
            PrivateKey classical = kf.generatePrivate(new PKCS8EncodedKeySpec(classicalPkcs8));
            PublicKey classicalPub = kf.generatePublic(new X509EncodedKeySpec(deriveSpki(classicalPkcs8)));
            MLDSAPrivateKeyParameters pqPriv = new MLDSAPrivateKeyParameters(MLDSAParameters.ml_dsa_65, pqPrivBytes);
            MLDSAPublicKeyParameters pqPub = pqPriv.getPublicKeyParameters();
            return new HybridKeyPair(classical, classicalPub, pqPriv, pqPub);
        } catch (GeneralSecurityException | java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Signs data with both algorithms. Returns the hybrid signature (base64 parts). */
    public HybridSignature sign(byte[] data) {
        try {
            Signature classical = Signature.getInstance("SHA256withECDSAinP1363Format");
            classical.initSign(classicalPrivate);
            classical.update(data);
            byte[] classicalSig = classical.sign();

            MLDSASigner pq = new MLDSASigner();
            pq.init(true, pqPrivate);
            pq.update(data, 0, data.length);
            byte[] pqSig = pq.generateSignature();

            return new HybridSignature(
                    Base64.getEncoder().encodeToString(classicalSig),
                    Base64.getEncoder().encodeToString(pqSig),
                    ALGORITHM_ID);
        } catch (GeneralSecurityException | org.bouncycastle.crypto.CryptoException
                 | org.bouncycastle.crypto.DataLengthException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Verifies both signatures against the versioned public key. Both must pass. */
    public static boolean verify(byte[] data, HybridSignature signature, byte[] publicKeyBytes) {
        if (!ALGORITHM_ID.equals(signature.algorithm())) return false;
        if (!tryParsePublicKey(publicKeyBytes)) return false;

        byte[] classicalSig, pqSig;
        try {
            classicalSig = Base64.getDecoder().decode(signature.classicalSignature());
            pqSig = Base64.getDecoder().decode(signature.pqSignature());
        } catch (IllegalArgumentException e) {
            return false;
        }

        try {
            int classicalLen = ((publicKeyBytes[1] & 0xFF) << 8) | (publicKeyBytes[2] & 0xFF);
            byte[] classicalSpki = Arrays.copyOfRange(publicKeyBytes, 3, 3 + classicalLen);
            byte[] pqPublic = Arrays.copyOfRange(publicKeyBytes, 3 + classicalLen, publicKeyBytes.length);

            KeyFactory kf = KeyFactory.getInstance("EC");
            PublicKey classicalPub = kf.generatePublic(new X509EncodedKeySpec(classicalSpki));
            Signature classical = Signature.getInstance("SHA256withECDSAinP1363Format");
            classical.initVerify(classicalPub);
            classical.update(data);
            boolean classicalOk = classical.verify(classicalSig);

            MLDSAPublicKeyParameters pqPub = new MLDSAPublicKeyParameters(MLDSAParameters.ml_dsa_65, pqPublic);
            MLDSASigner pq = new MLDSASigner();
            pq.init(false, pqPub);
            pq.update(data, 0, data.length);
            boolean pqOk = pq.verifySignature(pqSig);

            return classicalOk && pqOk;
        } catch (GeneralSecurityException | org.bouncycastle.crypto.DataLengthException e) {
            return false;
        }
    }

    private static boolean tryParsePublicKey(byte[] bytes) {
        if (bytes.length < 3 || bytes[0] != PUBLIC_KEY_VERSION) return false;
        int classicalLen = ((bytes[1] & 0xFF) << 8) | (bytes[2] & 0xFF);
        if (bytes.length < 3 + classicalLen) return false;
        return bytes.length > 3 + classicalLen;
    }

    /** Derives the X.509 SPKI for the public half of an EC PKCS8 private key. */
    private static byte[] deriveSpki(byte[] pkcs8) throws java.io.IOException {
        org.bouncycastle.asn1.pkcs.PrivateKeyInfo pki =
                org.bouncycastle.asn1.pkcs.PrivateKeyInfo.getInstance(
                        org.bouncycastle.asn1.ASN1Primitive.fromByteArray(pkcs8));
        org.bouncycastle.crypto.params.ECPrivateKeyParameters ecPriv =
                (org.bouncycastle.crypto.params.ECPrivateKeyParameters)
                        org.bouncycastle.crypto.util.PrivateKeyFactory.createKey(pki);
        org.bouncycastle.math.ec.ECPoint q = ecPriv.getParameters().getG()
                .multiply(ecPriv.getD()).normalize();
        org.bouncycastle.crypto.params.ECPublicKeyParameters ecPub =
                new org.bouncycastle.crypto.params.ECPublicKeyParameters(q, ecPriv.getParameters());
        return org.bouncycastle.crypto.util.SubjectPublicKeyInfoFactory
                .createSubjectPublicKeyInfo(ecPub).getEncoded();
    }
}
