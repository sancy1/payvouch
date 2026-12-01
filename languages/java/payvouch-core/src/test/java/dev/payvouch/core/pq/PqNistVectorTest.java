package dev.payvouch.core.pq;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import org.bouncycastle.crypto.params.ParametersWithContext;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPublicKeyParameters;
import org.bouncycastle.pqc.crypto.mldsa.MLDSASigner;
import org.junit.jupiter.api.Test;

/**
 * PV-36: official NIST ACVP ML-DSA sigVer vectors (FIPS 204).
 * Source: github.com/usnistgov/ACVP-Server gen-val/json-files/ML-DSA-sigVer-FIPS204
 * Downloaded 2026-11-29 to conformance/nist-vectors/.
 * Group tgId=3 is ML-DSA-65, external interface, pure (hashAlg=none).
 * Ported from dotnet PqNistVectorTests.
 */
class PqNistVectorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final HexFormat HEX = HexFormat.of();

    private static Path vectorsDir() throws IOException {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null
                && !Files.isRegularFile(dir.resolve("conformance/nist-vectors/ML-DSA-sigVer-internalProjection.json"))) {
            dir = dir.getParent();
        }
        if (dir == null) throw new IllegalStateException("repository root not found");
        return dir.resolve("conformance/nist-vectors");
    }

    private record Loaded(JsonNode group, Map<Integer, Boolean> expected) { }

    private static Loaded loadVectors() throws IOException {
        Path dir = vectorsDir();
        JsonNode projection = MAPPER.readTree(Files.readString(dir.resolve("ML-DSA-sigVer-internalProjection.json")));
        JsonNode expected = MAPPER.readTree(Files.readString(dir.resolve("ML-DSA-sigVer-expectedResults.json")));

        JsonNode group = null;
        for (JsonNode g : projection.get("testGroups")) {
            if (g.get("tgId").asInt() == 3) { // ML-DSA-65 external pure
                group = g;
                break;
            }
        }
        assertTrue(group != null && group.isObject());

        Map<Integer, Boolean> expectedMap = new HashMap<>();
        for (JsonNode g : expected.get("testGroups")) {
            if (g.get("tgId").asInt() != 3) continue;
            for (JsonNode t : g.get("tests")) {
                expectedMap.put(t.get("tcId").asInt(), t.get("testPassed").asBoolean());
            }
        }
        return new Loaded(group, expectedMap);
    }

    @Test
    void nistMlDsa65SigverVectors() throws IOException {
        Loaded loaded = loadVectors();
        JsonNode group = loaded.group();
        assertEquals("ML-DSA-65", group.get("parameterSet").asText());
        assertEquals("pure", group.get("preHash").asText());

        JsonNode tests = group.get("tests");
        assertTrue(tests.size() > 0);

        int checkedCount = 0;
        for (JsonNode test : tests) {
            int tcId = test.get("tcId").asInt();
            assertTrue(loaded.expected().containsKey(tcId), "missing expected result for tcId " + tcId);
            boolean shouldPass = loaded.expected().get(tcId);

            byte[] pk = HEX.parseHex(test.get("pk").asText());
            byte[] message = HEX.parseHex(test.get("message").asText());
            byte[] context = HEX.parseHex(test.get("context").asText());
            byte[] signature = HEX.parseHex(test.get("signature").asText());

            MLDSAPublicKeyParameters pub = new MLDSAPublicKeyParameters(MLDSAParameters.ml_dsa_65, pk);
            MLDSASigner signer = new MLDSASigner();
            signer.init(false, new ParametersWithContext(pub, context));
            signer.update(message, 0, message.length);
            boolean actual = signer.verifySignature(signature);
            assertEquals(shouldPass, actual, "tcId " + tcId);
            checkedCount++;
        }
        assertTrue(checkedCount >= 10, "expected at least 10 vectors, checked " + checkedCount);
    }
}
