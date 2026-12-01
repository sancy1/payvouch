package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.payvouch.core.idempotency.IdempotencyFingerprint;
import dev.payvouch.core.idempotency.IdempotencyKey;
import dev.payvouch.core.idempotency.MissingIdempotencyKeyException;
import dev.payvouch.core.storage.TenantContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.5-S1-U/I/S: durable idempotency and reservation. */
class IdempotencyTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static String vectorsDir() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve("conformance");
            if (Files.isDirectory(candidate)) return candidate.resolve("vectors").toString();
            dir = dir.getParent();
        }
        throw new IllegalStateException("conformance/ not found above " + Paths.get("").toAbsolutePath());
    }

    @Test
    void kitFingerprintVectors() throws Exception {
        JsonNode doc = MAPPER.readTree(Files.readString(Paths.get(vectorsDir(), "idempotency.json")));
        for (JsonNode v : doc.get("vectors")) {
            String canonical = v.get("canonicalJson").asText();
            assertEquals(v.get("expectedFingerprint").asText(), IdempotencyFingerprint.compute(canonical));
        }
    }

    @Test
    void keyValidation() {
        assertThrows(MissingIdempotencyKeyException.class, () -> IdempotencyKey.validate(null));
        assertThrows(MissingIdempotencyKeyException.class, () -> IdempotencyKey.validate(""));
        assertThrows(IllegalArgumentException.class,
                () -> IdempotencyKey.validate("a".repeat(201)));
        assertThrows(IllegalArgumentException.class, () -> IdempotencyKey.validate("bad\nkey"));
        assertEquals("order-1001", IdempotencyKey.validate("order-1001"));
    }

    private record Seed(UUID tenantId, UUID intentId) { }

    private static Seed seedTenantAndIntent() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 100, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenantId, intentId);
        return new Seed(tenantId, intentId);
    }

    private static String fingerprint(int amount) {
        return IdempotencyFingerprint.compute(
                "{\"amount\":{\"amountMinor\":\"" + amount + "\",\"currency\":\"NGN\"},\"idemKey\":\"k\",\"op\":\"charge\",\"tenantId\":\"t\"}");
    }

    @Test
    void c001100ConcurrentIdenticalRequestsMakeOneOperation() throws Exception {
        Seed seed = seedTenantAndIntent();
        IdempotencyStore store = new IdempotencyStore(TestDb.conn(TestDb.TEST_DB));
        TenantContext tenant = TenantContext.create(seed.tenantId());
        String fp = fingerprint(10000);

        List<CompletableFuture<ReservationResult>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tasks.add(store.reserve(tenant, "order-1001", fp, seed.intentId(), 1));
        }
        List<ReservationResult> results = tasks.stream().map(CompletableFuture::join).toList();

        long created = results.stream().filter(r -> r.kind() == ReservationKind.Created).count();
        long replay = results.stream().filter(r -> r.kind() == ReservationKind.Replay).count();
        assertEquals(1, created);
        assertEquals(99, replay);
        UUID createdOp = results.stream()
                .filter(r -> r.kind() == ReservationKind.Created).findFirst().orElseThrow().operationId();
        for (ReservationResult r : results) {
            if (r.kind() == ReservationKind.Replay) assertEquals(createdOp, r.operationId());
        }

        long opCount = TestDb.queryLong("SELECT COUNT(*) FROM operation WHERE tenant_id=?",
                TestDb.TEST_DB, seed.tenantId());
        assertEquals(1, opCount);
    }

    @Test
    void c002SameKeyDifferentAmountIsMismatch() throws Exception {
        Seed seed = seedTenantAndIntent();
        IdempotencyStore store = new IdempotencyStore(TestDb.conn(TestDb.TEST_DB));
        TenantContext tenant = TenantContext.create(seed.tenantId());

        ReservationResult first = store.reserve(tenant, "order-1001", fingerprint(10000), seed.intentId(), 1).join();
        assertEquals(ReservationKind.Created, first.kind());

        ReservationResult second = store.reserve(tenant, "order-1001", fingerprint(10001), seed.intentId(), 1).join();
        assertEquals(ReservationKind.Mismatch, second.kind());
    }

    @Test
    void sameKeyDifferentTenantIsAllowed() throws Exception {
        Seed a = seedTenantAndIntent();
        Seed b = seedTenantAndIntent();
        IdempotencyStore store = new IdempotencyStore(TestDb.conn(TestDb.TEST_DB));
        String fp = fingerprint(10000);

        ReservationResult ra = store.reserve(TenantContext.create(a.tenantId()), "order-1001", fp, a.intentId(), 1).join();
        ReservationResult rb = store.reserve(TenantContext.create(b.tenantId()), "order-1001", fp, b.intentId(), 1).join();
        assertEquals(ReservationKind.Created, ra.kind());
        assertEquals(ReservationKind.Created, rb.kind());
        assertNotEquals(ra.operationId(), rb.operationId());
    }

    @Test
    void failedReservationLeavesNoPartialState() throws Exception {
        Seed seed = seedTenantAndIntent();
        IdempotencyStore store = new IdempotencyStore(TestDb.conn(TestDb.TEST_DB));
        TenantContext tenant = TenantContext.create(seed.tenantId());
        UUID missingIntent = UUID.randomUUID(); // no payment_intent row: FK violation

        assertThrows(CompletionException.class,
                () -> store.reserve(tenant, "order-fail", fingerprint(10000), missingIntent, 1).join());

        long count = TestDb.queryLong(
                "SELECT COUNT(*) FROM idempotency_key WHERE tenant_id=? AND idem_key='order-fail'",
                TestDb.TEST_DB, seed.tenantId());
        assertEquals(0, count);
    }

    @Test
    void repeatRequestReplaysSameOperation() throws Exception {
        Seed seed = seedTenantAndIntent();
        IdempotencyStore store = new IdempotencyStore(TestDb.conn(TestDb.TEST_DB));
        TenantContext tenant = TenantContext.create(seed.tenantId());
        String fp = fingerprint(10000);

        ReservationResult first = store.reserve(tenant, "order-1001", fp, seed.intentId(), 1).join();
        ReservationResult second = store.reserve(tenant, "order-1001", fp, seed.intentId(), 1).join();
        assertEquals(ReservationKind.Created, first.kind());
        assertEquals(ReservationKind.Replay, second.kind());
        assertEquals(first.operationId(), second.operationId());
        assertNotNull(first.publicRef());
        assertEquals(first.publicRef(), second.publicRef());
    }
}
