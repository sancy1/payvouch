package dev.payvouch.provider.privy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.params.ECDomainParameters;
import org.bouncycastle.crypto.params.ECPrivateKeyParameters;
import org.bouncycastle.jce.ECNamedCurveTable;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.jce.spec.ECPrivateKeySpec;
import org.bouncycastle.openssl.PEMKeyPair;
import org.bouncycastle.openssl.PEMParser;
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter;

/**
 * PV-51: Privy authorization signature (privy-authorization-signature header).
 * Signs requests with ECDSA P-256/SHA256 over the RFC 8785-canonicalized payload:
 * {version:1, method, url, body, headers:{privy-app-id, ...}}.
 * Spec: https://docs.privy.io/controls/authorization-keys/using-owners/sign/direct-implementation
 * (read 2026-11-29). Signature is base64(DER). Multiple signers are comma-delimited.
 */
public final class PrivyAuthorizationSigner {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    static {
        if (java.security.Security.getProvider("BC") == null)
            java.security.Security.addProvider(new BouncyCastleProvider());
    }

    private final PrivateKey key;

    /** Creates a signer from a P-256 private key. */
    public PrivyAuthorizationSigner(PrivateKey key) {
        if (key == null) throw new IllegalArgumentException("key required");
        requireP256(key);
        this.key = key;
    }

    /** Privy authorization signatures require ECDSA P-256 (secp256r1). */
    private static void requireP256(PrivateKey key) {
        if (!(key instanceof java.security.interfaces.ECPrivateKey ec))
            throw new IllegalArgumentException("P-256 EC private key required");
        try {
            java.security.AlgorithmParameters params = java.security.AlgorithmParameters.getInstance("EC");
            params.init(new java.security.spec.ECGenParameterSpec("secp256r1"));
            java.security.spec.ECParameterSpec p256 =
                    params.getParameterSpec(java.security.spec.ECParameterSpec.class);
            java.security.spec.ECParameterSpec actual = ec.getParams();
            boolean same = actual.getCurve().getField().getFieldSize() == 256
                    && actual.getOrder().equals(p256.getOrder())
                    && actual.getCofactor() == p256.getCofactor()
                    && actual.getGenerator().getAffineX().equals(p256.getGenerator().getAffineX())
                    && actual.getGenerator().getAffineY().equals(p256.getGenerator().getAffineY());
            if (!same) throw new IllegalArgumentException("P-256 EC private key required");
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException("P-256 EC private key required", e);
        }
    }

    /** Creates a signer from a PEM-encoded EC private key (SEC1 or PKCS8). */
    public static PrivyAuthorizationSigner fromPem(String pem) {
        try {
            PEMParser parser = new PEMParser(new StringReader(pem));
            Object obj = parser.readObject();
            parser.close();
            JcaPEMKeyConverter converter = new JcaPEMKeyConverter()
                    .setProvider(new BouncyCastleProvider());
            PrivateKey key;
            if (obj instanceof PEMKeyPair keyPair) {
                key = converter.getPrivateKey(keyPair.getPrivateKeyInfo());
            } else if (obj instanceof org.bouncycastle.pkcs.PKCS8EncryptedPrivateKeyInfo) {
                throw new IllegalArgumentException("encrypted PEM keys are not supported");
            } else if (obj instanceof org.bouncycastle.asn1.pkcs.PrivateKeyInfo pki) {
                key = converter.getPrivateKey(pki);
            } else {
                throw new IllegalArgumentException("unsupported PEM object: " + obj);
            }
            return new PrivyAuthorizationSigner(key);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot parse PEM private key", e);
        }
    }

    /** Creates a signer from a base64-encoded PKCS8 private key. */
    public static PrivyAuthorizationSigner fromPkcs8Base64(String base64) {
        try {
            byte[] der = Base64.getDecoder().decode(base64);
            PKCS8EncodedKeySpec spec = new PKCS8EncodedKeySpec(der);
            // Try EC first, then fall back to explicit algorithm detection.
            KeyFactory kf = KeyFactory.getInstance("EC", "BC");
            return new PrivyAuthorizationSigner(kf.generatePrivate(spec));
        } catch (Exception e) {
            throw new IllegalStateException("Cannot parse PKCS8 private key", e);
        }
    }

    /**
     * Produces the privy-authorization-signature header value for a request.
     *
     * @param method HTTP method (POST/PUT/PATCH/DELETE)
     * @param url full request URL, no trailing slash
     * @param body request body as JSON (will be canonicalized)
     * @param appId Privy app ID (privy-app-id header)
     * @param idempotencyKey optional privy-idempotency-key header value
     * @param requestExpiry optional privy-request-expiry header value
     */
    public String sign(String method, String url, JsonNode body, String appId,
                       String idempotencyKey, String requestExpiry) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("privy-app-id", appId);
        if (idempotencyKey != null) headers.put("privy-idempotency-key", idempotencyKey);
        if (requestExpiry != null) headers.put("privy-request-expiry", requestExpiry);

        ObjectNode payload = MAPPER.createObjectNode();
        payload.put("version", 1);
        payload.put("method", method);
        payload.put("url", url);
        payload.set("body", body);
        ObjectNode headersNode = payload.putObject("headers");
        headers.forEach(headersNode::put);

        String canonical = CanonicalJson.canonicalize(payload);
        try {
            Signature sig = Signature.getInstance("SHA256withECDSA", "BC");
            sig.initSign(key);
            sig.update(canonical.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(sig.sign());
        } catch (Exception e) {
            throw new IllegalStateException("Signing failed", e);
        }
    }

    public String sign(String method, String url, JsonNode body, String appId) {
        return sign(method, url, body, appId, null, null);
    }

    /**
     * Loads signers from PRIVY_AUTH_PRIVATE_KEY_PKCS8 (comma-separated base64 PKCS8 keys,
     * one per quorum member). Returns null when unset. Keys are secrets — env only, never code.
     */
    public static List<PrivyAuthorizationSigner> fromEnvironment() {
        String raw = System.getenv("PRIVY_AUTH_PRIVATE_KEY_PKCS8");
        if (raw == null || raw.isBlank()) return null;
        List<PrivyAuthorizationSigner> signers = new ArrayList<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) signers.add(fromPkcs8Base64(trimmed));
        }
        return signers;
    }
}
