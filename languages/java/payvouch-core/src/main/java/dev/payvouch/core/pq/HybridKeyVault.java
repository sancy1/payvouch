package dev.payvouch.core.pq;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * PV-36: encryption-at-rest for hybrid private keys. Wraps {@link HybridKeyPair#exportPrivateKey()}
 * output with AES-256-GCM. The key-encryption-key (KEK) is supplied by the caller (e.g. from a secret
 * manager per PV-39); this class never stores or derives it.
 * Envelope format (versioned): [version=1][nonce 12B][tag 16B][ciphertext].
 */
public final class HybridKeyVault {
    private static final byte ENVELOPE_VERSION = 1;
    private static final int NONCE_SIZE = 12;
    private static final int TAG_SIZE = 16;

    private HybridKeyVault() { }

    /** Encrypts exported private key bytes. Returns the versioned envelope. */
    public static byte[] protect(byte[] privateKeyBytes, byte[] kek) {
        if (kek.length != 32)
            throw new IllegalArgumentException("KEK must be 32 bytes (AES-256).");

        byte[] nonce = new byte[NONCE_SIZE];
        new SecureRandom().nextBytes(nonce);

        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(kek, "AES"), new GCMParameterSpec(TAG_SIZE * 8, nonce));
            byte[] ciphertextWithTag = cipher.doFinal(privateKeyBytes);

            // JCA appends the tag to the ciphertext; split it out to match the C# envelope layout.
            int ctLen = ciphertextWithTag.length - TAG_SIZE;
            byte[] ciphertext = java.util.Arrays.copyOfRange(ciphertextWithTag, 0, ctLen);
            byte[] tag = java.util.Arrays.copyOfRange(ciphertextWithTag, ctLen, ciphertextWithTag.length);

            byte[] envelope = new byte[1 + NONCE_SIZE + TAG_SIZE + ciphertext.length];
            envelope[0] = ENVELOPE_VERSION;
            System.arraycopy(nonce, 0, envelope, 1, NONCE_SIZE);
            System.arraycopy(tag, 0, envelope, 1 + NONCE_SIZE, TAG_SIZE);
            System.arraycopy(ciphertext, 0, envelope, 1 + NONCE_SIZE + TAG_SIZE, ciphertext.length);
            return envelope;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Decrypts an envelope back to private key bytes for {@link HybridKeyPair#importPrivateKey}. */
    public static byte[] unprotect(byte[] envelope, byte[] kek) {
        if (kek.length != 32)
            throw new IllegalArgumentException("KEK must be 32 bytes (AES-256).");
        if (envelope.length < 1 + NONCE_SIZE + TAG_SIZE || envelope[0] != ENVELOPE_VERSION)
            throw new IllegalArgumentException("Unsupported or truncated key envelope.");

        byte[] nonce = java.util.Arrays.copyOfRange(envelope, 1, 1 + NONCE_SIZE);
        byte[] tag = java.util.Arrays.copyOfRange(envelope, 1 + NONCE_SIZE, 1 + NONCE_SIZE + TAG_SIZE);
        byte[] ciphertext = java.util.Arrays.copyOfRange(envelope, 1 + NONCE_SIZE + TAG_SIZE, envelope.length);

        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(kek, "AES"), new GCMParameterSpec(TAG_SIZE * 8, nonce));
            // JCA expects tag appended to ciphertext.
            byte[] ciphertextWithTag = new byte[ciphertext.length + tag.length];
            System.arraycopy(ciphertext, 0, ciphertextWithTag, 0, ciphertext.length);
            System.arraycopy(tag, 0, ciphertextWithTag, ciphertext.length, tag.length);
            return cipher.doFinal(ciphertextWithTag);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
