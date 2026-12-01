package dev.payvouch.core.pq;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** PV-36: hybrid ECDSA P-256 + ML-DSA-65 sign/verify roundtrip. */
class HybridKeyPairTest {

    @Test
    void signVerifyRoundtrip() {
        HybridKeyPair pair = HybridKeyPair.generate();
        byte[] publicKey = pair.exportPublicKey();
        byte[] data = "payvouch-evidence".getBytes(StandardCharsets.UTF_8);

        HybridSignature sig = pair.sign(data);
        assertTrue(HybridKeyPair.verify(data, sig, publicKey));
    }

    @Test
    void tamperedDataFails() {
        HybridKeyPair pair = HybridKeyPair.generate();
        byte[] publicKey = pair.exportPublicKey();
        HybridSignature sig = pair.sign("original".getBytes(StandardCharsets.UTF_8));

        assertFalse(HybridKeyPair.verify("tampered".getBytes(StandardCharsets.UTF_8), sig, publicKey));
    }

    @Test
    void tamperedSignatureFails() {
        HybridKeyPair pair = HybridKeyPair.generate();
        byte[] publicKey = pair.exportPublicKey();
        HybridSignature sig = pair.sign("data".getBytes(StandardCharsets.UTF_8));

        byte[] pqSig = Base64.getDecoder().decode(sig.pqSignature());
        pqSig[0] ^= 0x01;
        HybridSignature forged = new HybridSignature(sig.classicalSignature(),
                Base64.getEncoder().encodeToString(pqSig), sig.algorithm());
        assertFalse(HybridKeyPair.verify("data".getBytes(StandardCharsets.UTF_8), forged, publicKey));
    }

    @Test
    void wrongKeyFails() {
        HybridKeyPair signer = HybridKeyPair.generate();
        HybridKeyPair other = HybridKeyPair.generate();
        byte[] data = "data".getBytes(StandardCharsets.UTF_8);
        HybridSignature sig = signer.sign(data);
        assertFalse(HybridKeyPair.verify(data, sig, other.exportPublicKey()));
    }

    @Test
    void privateKeyRoundtrip() {
        HybridKeyPair pair = HybridKeyPair.generate();
        byte[] publicKey = pair.exportPublicKey();
        byte[] privateKey = pair.exportPrivateKey();

        HybridKeyPair restored = HybridKeyPair.importPrivateKey(privateKey);
        byte[] data = "roundtrip".getBytes(StandardCharsets.UTF_8);
        HybridSignature sig = restored.sign(data);
        assertTrue(HybridKeyPair.verify(data, sig, publicKey));
    }

    @Test
    void wrongAlgorithmIdFails() {
        HybridKeyPair pair = HybridKeyPair.generate();
        byte[] publicKey = pair.exportPublicKey();
        HybridSignature sig = pair.sign("data".getBytes(StandardCharsets.UTF_8));
        HybridSignature wrongAlgo = new HybridSignature(sig.classicalSignature(),
                sig.pqSignature(), "other-algorithm");
        assertFalse(HybridKeyPair.verify("data".getBytes(StandardCharsets.UTF_8), wrongAlgo, publicKey));
    }

    @Test
    void malformedPublicKeyFails() {
        HybridKeyPair pair = HybridKeyPair.generate();
        HybridSignature sig = pair.sign("data".getBytes(StandardCharsets.UTF_8));
        assertFalse(HybridKeyPair.verify("data".getBytes(StandardCharsets.UTF_8), sig, new byte[]{1, 2, 3}));
    }
}
