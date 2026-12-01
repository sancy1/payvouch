package dev.payvouch.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** T-P0.4-S1-U: vector files parse and validate (ported from dotnet VectorFilesTests). */
class VectorFilesTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Pattern HEX64 = Pattern.compile("^[0-9a-f]{64}$");

    private static Path root() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("conformance"))) {
            dir = dir.getParent();
        }
        if (dir == null) throw new IllegalStateException("repository root not found");
        return dir;
    }

    private static JsonNode load(String name) throws IOException {
        return MAPPER.readTree(Files.readString(
                root().resolve("conformance").resolve("vectors").resolve(name)));
    }

    @Test
    void intentDigestVectorsParseAndHave64HexDigests() throws IOException {
        JsonNode doc = load("intent-digest.json");
        JsonNode vectors = doc.get("vectors");
        assertTrue(vectors.size() >= 3);
        for (JsonNode v : vectors) {
            String canon = v.get("canonicalJson").asText();
            MAPPER.readTree(canon); // must be valid JSON
            String digest = v.get("expectedDigest").asText();
            assertTrue(HEX64.matcher(digest).matches(), digest);
        }
        assertTrue(doc.get("mutations").size() > 0);
    }

    @Test
    void idempotencyVectorsHaveFingerprints() throws IOException {
        JsonNode doc = load("idempotency.json");
        for (JsonNode v : doc.get("vectors")) {
            assertTrue(HEX64.matcher(v.get("expectedFingerprint").asText()).matches());
            MAPPER.readTree(v.get("canonicalJson").asText());
        }
    }

    @Test
    void identityVectorsMatchThePublicRefPattern() throws IOException {
        JsonNode doc = load("identity.json");
        Pattern pattern = Pattern.compile(doc.get("publicRefPattern").asText());
        for (JsonNode r : doc.get("valid")) {
            assertTrue(pattern.matcher(r.asText()).matches(), r.asText());
        }
        for (JsonNode r : doc.get("invalid")) {
            assertFalse(pattern.matcher(r.get("ref").asText()).matches(), r.get("ref").asText());
        }
    }

    @Test
    void moneyVectorsCoverValidAndInvalid() throws IOException {
        JsonNode doc = load("money.json");
        assertTrue(doc.get("valid").size() >= 5);
        assertTrue(doc.get("invalid").size() >= 8);
        assertTrue(doc.get("arithmetic").size() >= 4);
    }

    @Test
    void allocationVectorsParse() throws IOException {
        JsonNode doc = load("money-allocation.json");
        JsonNode vectors = doc.get("vectors");
        assertTrue(vectors.size() >= 8);
        for (JsonNode v : vectors) {
            assertTrue(Long.parseLong(v.get("amountMinor").asText()) >= 0
                    || v.get("amountMinor").asText().startsWith("-"));
            assertEquals(v.get("weights").size(), v.get("expected").size());
        }
    }
}
