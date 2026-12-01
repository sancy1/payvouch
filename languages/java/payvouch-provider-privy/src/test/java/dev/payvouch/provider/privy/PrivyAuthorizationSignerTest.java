package dev.payvouch.provider.privy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import org.junit.jupiter.api.Test;

/** PV-51: Privy authorization signature (quorum co-signing) tests. */
class PrivyAuthorizationSignerTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static KeyPair newP256() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp256r1"));
        return kpg.generateKeyPair();
    }

    private static PrivyAuthorizationSigner newSigner(KeyPair kp) {
        return new PrivyAuthorizationSigner(kp.getPrivate());
    }

    private static String canonicalPayload(String method, String url, JsonNode body, String appId,
                                            String idempotencyKey) {
        ObjectNode payload = MAPPER.createObjectNode();
        payload.put("version", 1);
        payload.put("method", method);
        payload.put("url", url);
        payload.set("body", body);
        ObjectNode headers = payload.putObject("headers");
        headers.put("privy-app-id", appId);
        if (idempotencyKey != null) headers.put("privy-idempotency-key", idempotencyKey);
        return CanonicalJson.canonicalize(payload);
    }

    private static boolean verify(PublicKey publicKey, String canonical, String signatureB64) throws Exception {
        Signature sig = Signature.getInstance("SHA256withECDSA");
        sig.initVerify(publicKey);
        sig.update(canonical.getBytes(StandardCharsets.UTF_8));
        return sig.verify(Base64.getDecoder().decode(signatureB64));
    }

    @Test
    void signProducesValidP256DerSignature() throws Exception {
        KeyPair kp = newP256();
        PrivyAuthorizationSigner signer = newSigner(kp);
        JsonNode body = MAPPER.readTree("{\"method\":\"eth_signTransaction\",\"params\":{\"transaction\":{\"to\":\"0xabc\"}}}");
        String sig = signer.sign("POST", "https://api.privy.io/v1/wallets/w1/rpc", body, "app_123");

        String canonical = canonicalPayload("POST", "https://api.privy.io/v1/wallets/w1/rpc", body, "app_123", null);
        assertTrue(verify(kp.getPublic(), canonical, sig));
    }

    @Test
    void canonicalJsonSortsKeysAndMinimizes() throws Exception {
        JsonNode doc = MAPPER.readTree("{\"b\":1,\"a\":{\"y\":true,\"x\":\"hi\"}}");
        assertEquals("{\"a\":{\"x\":\"hi\",\"y\":true},\"b\":1}", CanonicalJson.canonicalize(doc));
    }

    @Test
    void signChangesWithBody() throws Exception {
        PrivyAuthorizationSigner signer = newSigner(newP256());
        JsonNode body1 = MAPPER.readTree("{\"a\":1}");
        JsonNode body2 = MAPPER.readTree("{\"a\":2}");
        String url = "https://api.privy.io/v1/wallets/w1/rpc";
        assertNotEquals(signer.sign("POST", url, body1, "app"),
                signer.sign("POST", url, body2, "app"));
    }

    @Test
    void signChangesWithUrl() throws Exception {
        PrivyAuthorizationSigner signer = newSigner(newP256());
        JsonNode body = MAPPER.readTree("{\"a\":1}");
        assertNotEquals(
                signer.sign("POST", "https://api.privy.io/v1/wallets/w1/rpc", body, "app"),
                signer.sign("POST", "https://api.privy.io/v1/wallets/w2/rpc", body, "app"));
    }

    @Test
    void signIncludesIdempotencyKeyInPayload() throws Exception {
        KeyPair kp = newP256();
        PrivyAuthorizationSigner signer = newSigner(kp);
        JsonNode body = MAPPER.readTree("{\"a\":1}");
        String url = "https://api.privy.io/v1/wallets/w1/rpc";
        String sig = signer.sign("POST", url, body, "app", "idem-1", null);

        String canonical = canonicalPayload("POST", url, body, "app", "idem-1");
        assertTrue(verify(kp.getPublic(), canonical, sig));
    }

    @Test
    void rejectsNonP256Key() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
        kpg.initialize(new ECGenParameterSpec("secp384r1"));
        KeyPair kp = kpg.generateKeyPair();
        PrivateKey p384 = kp.getPrivate();
        assertThrows(IllegalArgumentException.class, () -> new PrivyAuthorizationSigner(p384));
    }
}
