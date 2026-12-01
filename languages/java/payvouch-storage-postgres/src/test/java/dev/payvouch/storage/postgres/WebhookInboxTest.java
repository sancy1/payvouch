package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.money.Money;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.providers.ProviderProfileLoader;
import dev.payvouch.testing.FakeBehaviour;
import dev.payvouch.testing.FakeProvider;
import dev.payvouch.testing.FakeWebhookVerifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.6-S1-U/I/S: webhook inbox with signature, replay and body controls. */
class WebhookInboxTest {

    private static final String SECRET = "test-webhook-secret";
    private static final FakeWebhookVerifier VERIFIER = new FakeWebhookVerifier(SECRET);

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static String profilesDir() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve("conformance");
            if (Files.isDirectory(candidate)) return candidate.resolve("provider-profiles").toString();
            dir = dir.getParent();
        }
        throw new IllegalStateException("conformance/ not found above " + Paths.get("").toAbsolutePath());
    }

    private static ProviderProfile paystackProfile() {
        return ProviderProfileLoader.loadFile(
                Paths.get(profilesDir(), "paystack", "profile.yaml").toString());
    }

    private record Seed(UUID tenantId, UUID operationId) { }

    private static Seed seedUnknown(String reference) throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 10000, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenantId, intentId);
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'CREATED')",
                TestDb.TEST_DB, tenantId, operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);
        FakeProvider fake = new FakeProvider();
        fake.script(reference, FakeBehaviour.LoseResponse);
        ExecutionEngine engine = new ExecutionEngine(new OperationStore(TestDb.conn(TestDb.TEST_DB)));
        InitiateRequest request = new InitiateRequest(reference, Money.of(10000, "NGN"),
                "payer", "payee", "order-1", List.of("card"), null);
        engine.execute(TenantContext.create(tenantId), operationId, fake, request).join();
        return new Seed(tenantId, operationId);
    }

    private static byte[] body(String eventId, String reference) {
        return ("{\"eventId\":\"" + eventId + "\",\"reference\":\"" + reference
                + "\",\"type\":\"payment.completed\"}").getBytes(StandardCharsets.UTF_8);
    }

    private static Map<String, String> signedHeaders(byte[] body) {
        Map<String, String> headers = new HashMap<>();
        headers.put(FakeWebhookVerifier.SIGNATURE_HEADER, VERIFIER.sign(body));
        return headers;
    }

    @Test
    void signatureVectorsWithTestSecret() {
        byte[] body = body("evt-1", "req-1");
        String signature = VERIFIER.sign(body);
        assertEquals(signature, VERIFIER.sign(body)); // deterministic
        assertTrue(VERIFIER.verify(body, signedHeaders(body)));
        assertFalse(VERIFIER.verify(body,
                Map.of(FakeWebhookVerifier.SIGNATURE_HEADER, "wrong")));
        assertFalse(VERIFIER.verify(body, Map.of()));
        // Truncated body fails verification.
        assertFalse(VERIFIER.verify(Arrays.copyOf(body, body.length - 1), signedHeaders(body)));
    }

    @Test
    void c007ForgedWebhookChangesNothing() throws Exception {
        Seed seed = seedUnknown("req-c7");
        WebhookInbox inbox = new WebhookInbox(TestDb.conn(TestDb.TEST_DB),
                new OperationStore(TestDb.conn(TestDb.TEST_DB)));
        byte[] body = body("evt-c7", "req-c7");
        WebhookReceipt receipt = inbox.receive(TenantContext.create(seed.tenantId()), "fake", body,
                Map.of(FakeWebhookVerifier.SIGNATURE_HEADER, "forged"), VERIFIER).join();
        assertEquals(WebhookReceiptKind.Rejected, receipt.kind());

        OperationStore.OperationState state = new OperationStore(TestDb.conn(TestDb.TEST_DB))
                .getOperationState(TenantContext.create(seed.tenantId()), seed.operationId()).join();
        assertEquals("UNKNOWN", state.executionState());

        long count = TestDb.queryLong("SELECT COUNT(*) FROM webhook_inbox WHERE tenant_id=?",
                TestDb.TEST_DB, seed.tenantId());
        assertEquals(0, count);
    }

    @Test
    void c008DuplicateWebhookHasOneEffect() throws Exception {
        Seed seed = seedUnknown("req-c8");
        WebhookInbox inbox = new WebhookInbox(TestDb.conn(TestDb.TEST_DB),
                new OperationStore(TestDb.conn(TestDb.TEST_DB)));
        TenantContext tenant = TenantContext.create(seed.tenantId());
        byte[] body = body("evt-c8", "req-c8");
        Map<String, String> headers = signedHeaders(body);

        FakeProvider fake = new FakeProvider();
        ProviderProfile profile = paystackProfile();
        for (int i = 0; i < 5; i++) {
            WebhookReceipt receipt = inbox.receive(tenant, "fake", body, headers, VERIFIER).join();
            assertEquals(i == 0 ? WebhookReceiptKind.Stored : WebhookReceiptKind.Duplicate, receipt.kind());
        }
        String finalState = inbox.process(tenant, "fake", "evt-c8", fake, profile).join();
        assertEquals("SUCCEEDED", finalState);

        OperationStore.OperationState state = new OperationStore(TestDb.conn(TestDb.TEST_DB))
                .getOperationState(tenant, seed.operationId()).join();
        assertEquals("SUCCEEDED", state.executionState());

        // Exactly one state change (one confirmed_success event).
        long count = TestDb.queryLong(
                "SELECT COUNT(*) FROM operation_event WHERE tenant_id=? AND operation_id=? AND event_type='confirmed_success'",
                TestDb.TEST_DB, seed.tenantId(), seed.operationId());
        assertEquals(1, count);
    }

    @Test
    void c009OutOfOrderWebhooksCannotMoveStateBackwards() throws Exception {
        Seed seed = seedUnknown("req-c9");
        WebhookInbox inbox = new WebhookInbox(TestDb.conn(TestDb.TEST_DB),
                new OperationStore(TestDb.conn(TestDb.TEST_DB)));
        TenantContext tenant = TenantContext.create(seed.tenantId());
        FakeProvider fake = new FakeProvider();
        ProviderProfile profile = paystackProfile();

        byte[] success = body("evt-c9-success", "req-c9");
        inbox.receive(tenant, "fake", success, signedHeaders(success), VERIFIER).join();
        inbox.process(tenant, "fake", "evt-c9-success", fake, profile).join();

        // Older pending event arrives after success.
        byte[] pending = body("evt-c9-pending", "req-c9");
        inbox.receive(tenant, "fake", pending, signedHeaders(pending), VERIFIER).join();
        inbox.process(tenant, "fake", "evt-c9-pending", fake, profile).join();

        OperationStore.OperationState state = new OperationStore(TestDb.conn(TestDb.TEST_DB))
                .getOperationState(tenant, seed.operationId()).join();
        assertEquals("SUCCEEDED", state.executionState());
    }

    @Test
    void bodySizeLimitAndMalformedBody() throws Exception {
        Seed seed = seedUnknown("req-size");
        WebhookInbox inbox = new WebhookInbox(TestDb.conn(TestDb.TEST_DB),
                new OperationStore(TestDb.conn(TestDb.TEST_DB)));
        TenantContext tenant = TenantContext.create(seed.tenantId());

        byte[] big = new byte[WebhookInbox.MAX_BODY_BYTES + 1];
        WebhookReceipt bigReceipt = inbox.receive(tenant, "fake", big, Map.of(), VERIFIER).join();
        assertEquals(WebhookReceiptKind.Rejected, bigReceipt.kind());
        assertEquals("body_too_large", bigReceipt.reason());

        byte[] malformed = "not json".getBytes(StandardCharsets.UTF_8);
        WebhookReceipt malformedReceipt = inbox.receive(tenant, "fake", malformed,
                signedHeaders(malformed), VERIFIER).join();
        assertEquals(WebhookReceiptKind.Rejected, malformedReceipt.kind());
    }

    @Test
    void unknownOperationIsIgnoredNotApplied() throws Exception {
        UUID tenantId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        WebhookInbox inbox = new WebhookInbox(TestDb.conn(TestDb.TEST_DB),
                new OperationStore(TestDb.conn(TestDb.TEST_DB)));
        TenantContext tenant = TenantContext.create(tenantId);
        byte[] body = body("evt-orphan", "req-nonexistent");
        inbox.receive(tenant, "fake", body, signedHeaders(body), VERIFIER).join();
        String result = inbox.process(tenant, "fake", "evt-orphan", new FakeProvider(), paystackProfile()).join();
        assertEquals("IGNORED", result);
    }
}
