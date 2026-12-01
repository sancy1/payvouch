package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.payvouch.core.intents.IntentLimits;
import dev.payvouch.core.intents.PaymentIntent;
import dev.payvouch.core.money.Money;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.3-S2-U/I/S: payment intent and canonical digest. */
class IntentTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static Path root() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("conformance"))) {
            dir = dir.getParent();
        }
        if (dir == null) throw new IllegalStateException("repository root not found");
        return dir;
    }

    private static JsonNode vectors() throws IOException {
        return MAPPER.readTree(Files.readString(root().resolve("conformance/vectors/intent-digest.json")));
    }

    private static JsonNode meta(String json) throws IOException {
        return MAPPER.readTree(json);
    }

    private static PaymentIntent vectorIntent(String name) throws IOException {
        UUID tenant = UUID.fromString("0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0e");
        return switch (name) {
            case "minimal-ngn" -> new PaymentIntent(
                    UUID.fromString("0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0d"), 1, tenant,
                    Money.of(10000, "NGN"), "payer_001", "payee_001", "order-1001",
                    List.of(), null, null, Map.of());
            case "full-usd-utf8" -> new PaymentIntent(
                    UUID.fromString("0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0f"), 2, tenant,
                    Money.of(2500, "USD"), "payer_002", "payee_002", "invoice-77",
                    List.of("card", "bank_transfer"), Instant.parse("2026-12-01T12:00:00Z"),
                    new IntentLimits(1),
                    Map.of("note", meta("\"utf8-✓\""), "order", meta("\"A-1\"")));
            case "boundary-max-jpy" -> new PaymentIntent(
                    UUID.fromString("0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c10"), 1, tenant,
                    Money.of(Long.MAX_VALUE, "JPY"), "payer_003", "payee_003", "boundary-max",
                    List.of("bank_transfer"), null, null, Map.of());
            default -> throw new IllegalArgumentException(name);
        };
    }

    @Test
    void specVectorsProduceIdenticalCanonicalJsonAndDigests() throws IOException {
        for (JsonNode v : vectors().get("vectors")) {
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
        String expected = vectors().get("mutations").get(0).get("expectedDigest").asText();
        assertEquals(expected, mutated.digest());
        assertNotEquals(v1.digest(), mutated.digest());

        PaymentIntent v2 = v1.revise(Money.of(10001, "NGN"), null, null, null, null,
                null, false, null, false, null);
        assertEquals(2, v2.version());
        assertNotEquals(v1.digest(), v2.digest());
        assertEquals(v1.intentId(), v2.intentId());
    }

    @Test
    void canonicalJsonSortsKeysAndEscapesUnicode() throws IOException {
        Map<String, JsonNode> metadata = new HashMap<>();
        metadata.put("b", MAPPER.readTree("1"));
        metadata.put("a", MAPPER.readTree("\"x\\u2028y\""));
        PaymentIntent intent = new PaymentIntent(
                UUID.randomUUID(), 1, UUID.randomUUID(), Money.of(1, "NGN"),
                "p", "e", "test", List.of(), null, null, metadata);
        String canonical = intent.toCanonicalJson();
        assertTrue(canonical.contains("\"metadata\":{\"a\":\"x\\u2028y\",\"b\":1}"), canonical);
    }

    @Test
    void sensitiveDataIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new PaymentIntent(
                UUID.randomUUID(), 1, UUID.randomUUID(), Money.of(1, "NGN"),
                "p", "e", "card 4111 1111 1111 1111", List.of(), null, null, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> {
            try {
                new PaymentIntent(UUID.randomUUID(), 1, UUID.randomUUID(), Money.of(1, "NGN"),
                        "p", "e", "ok", List.of(), null, null,
                        Map.of("note", MAPPER.readTree("\"4111 1111 1111 1111\"")));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        });
    }

    @Test
    void persistTwoVersionsOfOneIntent() throws Exception {
        UUID tenantId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);

        PaymentIntent v1 = PaymentIntent.create(tenantId, Money.of(10000, "NGN"), "payer", "payee",
                "order-1", List.of(), null, null, Map.of());
        PaymentIntent v2 = v1.revise(Money.of(10001, "NGN"), null, null, null, null,
                null, false, null, false, null);
        PostgresIntentStore store = new PostgresIntentStore(TestDb.conn(TestDb.TEST_DB));
        store.save(v1).join();
        store.save(v2).join();

        StoredIntent stored1 = store.get(tenantId, v1.intentId(), 1).join();
        StoredIntent stored2 = store.get(tenantId, v1.intentId(), 2).join();
        assertNotNull(stored1);
        assertNotNull(stored2);
        assertEquals(v1.digest(), stored1.digest());
        assertEquals(v2.digest(), stored2.digest());
        assertNotEquals(stored1.digest(), stored2.digest());
        assertEquals(v1.toCanonicalJson(), stored1.canonicalJson());
    }
}
