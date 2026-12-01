package dev.payvouch.core.intents;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import dev.payvouch.core.money.Money;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** T-P1.3-S2-U/I/S: payment intent and canonical digest (ported from dotnet IntentTests, minus DB case). */
class IntentTest {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final UUID TENANT = UUID.fromString("0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0e");

    private static Path root() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("conformance"))) {
            dir = dir.getParent();
        }
        if (dir == null) throw new IllegalStateException("repository root not found");
        return dir;
    }

    private static PaymentIntent vectorIntent(String name) {
        return switch (name) {
            case "minimal-ngn" -> new PaymentIntent(
                    UUID.fromString("0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0d"), 1, TENANT,
                    Money.of(10000, "NGN"), "payer_001", "payee_001", "order-1001",
                    List.of(), null, null, Map.of());
            case "full-usd-utf8" -> new PaymentIntent(
                    UUID.fromString("0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0f"), 2, TENANT,
                    Money.of(2500, "USD"), "payer_002", "payee_002", "invoice-77",
                    List.of("card", "bank_transfer"), Instant.parse("2026-12-01T12:00:00Z"),
                    new IntentLimits(1),
                    Map.of("note", TextNode.valueOf("utf8-✓"), "order", TextNode.valueOf("A-1")));
            case "boundary-max-jpy" -> new PaymentIntent(
                    UUID.fromString("0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c10"), 1, TENANT,
                    Money.of(Long.MAX_VALUE, "JPY"), "payer_003", "payee_003", "boundary-max",
                    List.of("bank_transfer"), null, null, Map.of());
            default -> throw new IllegalArgumentException(name);
        };
    }

    @Test
    void specVectorsProduceIdenticalCanonicalJsonAndDigests() throws IOException {
        JsonNode doc = MAPPER.readTree(Files.readString(
                root().resolve("conformance/vectors/intent-digest.json")));
        for (JsonNode v : doc.get("vectors")) {
            String name = v.get("name").asText();
            PaymentIntent intent = vectorIntent(name);
            assertEquals(v.get("canonicalJson").asText(), intent.toCanonicalJson(), name);
            assertEquals(v.get("expectedDigest").asText(), intent.digest(), name);
        }
    }

    @Test
    void criticalFieldChangeChangesDigestAndVersion() throws IOException {
        PaymentIntent v1 = vectorIntent("minimal-ngn");
        PaymentIntent mutated = new PaymentIntent(
                v1.intentId(), 1, v1.tenantId(), Money.of(10001, "NGN"),
                v1.payerRef(), v1.payeeRef(), v1.purpose(), v1.methods(), v1.expiresAt(),
                v1.limits(), v1.metadata());
        JsonNode doc = MAPPER.readTree(Files.readString(
                root().resolve("conformance/vectors/intent-digest.json")));
        String expected = doc.get("mutations").get(0).get("expectedDigest").asText();
        assertEquals(expected, mutated.digest());
        assertNotEquals(v1.digest(), mutated.digest());

        PaymentIntent v2 = v1.revise(Money.of(10001, "NGN"), null, null, null,
                null, null, false, null, false, null);
        assertEquals(2, v2.version());
        assertNotEquals(v1.digest(), v2.digest());
        assertEquals(v1.intentId(), v2.intentId());
    }

    @Test
    void canonicalJsonSortsKeysAndEscapesUnicode() {
        PaymentIntent intent = new PaymentIntent(
                UUID.randomUUID(), 1, UUID.randomUUID(), Money.of(1, "NGN"),
                "p", "e", "test", List.of(), null, null,
                Map.of("b", MAPPER.getNodeFactory().numberNode(1),
                        "a", TextNode.valueOf("x y")));
        String canonical = intent.toCanonicalJson();
        assertTrue(canonical.contains("\"metadata\":{\"a\":\"x\\u2028y\",\"b\":1}"), canonical);
    }

    @Test
    void sensitiveDataIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new PaymentIntent(
                UUID.randomUUID(), 1, UUID.randomUUID(), Money.of(1, "NGN"),
                "p", "e", "card 4111 1111 1111 1111", List.of(), null, null, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> new PaymentIntent(
                UUID.randomUUID(), 1, UUID.randomUUID(), Money.of(1, "NGN"),
                "p", "e", "ok", List.of(), null, null,
                Map.of("note", TextNode.valueOf("4111 1111 1111 1111"))));
    }
}
