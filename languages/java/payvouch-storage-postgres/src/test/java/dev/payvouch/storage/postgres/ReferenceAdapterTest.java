package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.execution.Outcome;
import dev.payvouch.core.execution.OutcomeKind;
import dev.payvouch.core.money.Money;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.InitiateResult;
import dev.payvouch.core.providers.ProviderErrorKind;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.providers.StatusResult;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.providers.ReferenceProviderAdapter;
import dev.payvouch.testing.FakeBehaviour;
import dev.payvouch.testing.FakeProviderServer;
import dev.payvouch.testing.StaticSecretSource;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.6-S2-U/I/S: reference adapter over HTTP and redirect customer action. */
class ReferenceAdapterTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static ProviderProfile fakeProfile() {
        return new ProviderProfile("fake", 1, false, false, Map.of());
    }

    private static InitiateRequest request(String reference) {
        return new InitiateRequest(reference, Money.of(10000, "NGN"), "payer", "payee",
                "order-1", List.of("card"), null);
    }

    @Test
    void mappingTestsFromRecordedFixtures() {
        InitiateResult accepted = ReferenceProviderAdapter.mapInitiate(
                "{\"accepted\":true,\"providerRef\":\"fake-req-1\"}");
        assertTrue(accepted.accepted());
        assertEquals("fake-req-1", accepted.providerRef());
        assertEquals(null, accepted.nextAction());

        InitiateResult rejected = ReferenceProviderAdapter.mapInitiate(
                "{\"accepted\":false,\"error\":{\"kind\":\"Rejected\",\"code\":\"card_declined\",\"message\":\"declined\"}}");
        assertFalse(rejected.accepted());
        assertEquals(ProviderErrorKind.REJECTED, rejected.error().kind());

        InitiateResult redirect = ReferenceProviderAdapter.mapInitiate(
                "{\"accepted\":true,\"providerRef\":\"fake-req-2\",\"nextAction\":{\"kind\":\"redirect\",\"url\":\"http://x/pay\",\"expiresAt\":\"2030-01-01T00:00:00+00:00\"}}");
        assertNotNull(redirect.nextAction());
        assertEquals("redirect", redirect.nextAction().kind());
        assertEquals("http://x/pay", redirect.nextAction().url());

        StatusResult status = ReferenceProviderAdapter.mapStatus(
                "{\"status\":\"accepted\",\"providerRef\":\"fake-req-1\",\"amountMinor\":10000,\"currency\":\"NGN\"}");
        assertEquals("accepted", status.status());
        assertEquals(10000L, status.amountMinor());
        assertEquals("NGN", status.currency());
    }

    @Test
    void contractSuitePassesAgainstFakeOverHttp() throws Exception {
        try (FakeProviderServer server = new FakeProviderServer()) {
            server.start();
            ReferenceProviderAdapter adapter = new ReferenceProviderAdapter(server.baseUrl(),
                    new StaticSecretSource(new String[]{"webhook-secret"},
                            new String[]{"test-webhook-secret"}),
                    "webhook-secret", Duration.ofSeconds(5));

            assertTrue(adapter.capabilities().initiate());
            assertTrue(adapter.capabilities().statusQuery());
            assertTrue(adapter.capabilities().webhookVerification());

            InitiateResult accepted = adapter.initiate(request("req-http-ok")).join();
            assertTrue(accepted.accepted());
            assertEquals("fake-req-http-ok", accepted.providerRef());

            server.script("req-http-no", FakeBehaviour.Reject);
            InitiateResult rejected = adapter.initiate(request("req-http-no")).join();
            assertFalse(rejected.accepted());
            assertEquals(ProviderErrorKind.REJECTED, rejected.error().kind());

            server.script("req-http-slow", FakeBehaviour.Delay);
            // The adapter's own HTTP timeout turns the delay into a TIMEOUT result (Unknown, never failure).
            InitiateResult slow = adapter.initiate(request("req-http-slow")).join();
            assertFalse(slow.accepted());
            assertEquals(ProviderErrorKind.TIMEOUT, slow.error().kind());

            server.script("req-http-lost", FakeBehaviour.AcceptThenLoseResponse);
            InitiateResult lost = adapter.initiate(request("req-http-lost")).join();
            assertFalse(lost.accepted());
            assertEquals(ProviderErrorKind.TIMEOUT, lost.error().kind());

            StatusResult status = adapter.queryStatus("req-http-ok").join();
            assertEquals("accepted", status.status());

            byte[] body = "{\"eventId\":\"evt-1\"}".getBytes(StandardCharsets.UTF_8);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec("test-webhook-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String signature = HexFormat.of().formatHex(mac.doFinal(body)).toLowerCase(java.util.Locale.ROOT);
            var verified = adapter.verifyWebhook(body, Map.of("x-fake-signature", signature)).join();
            assertTrue(verified.verified());
            var forged = adapter.verifyWebhook(body, Map.of("x-fake-signature", "wrong")).join();
            assertFalse(forged.verified());
        }
    }

    @Test
    void redirectNextActionWithExpiry() throws Exception {
        try (FakeProviderServer server = new FakeProviderServer()) {
            server.start();
            server.script("req-redirect", FakeBehaviour.Redirect);
            ReferenceProviderAdapter adapter = new ReferenceProviderAdapter(server.baseUrl(),
                    new StaticSecretSource(new String[]{"webhook-secret"},
                            new String[]{"test-webhook-secret"}),
                    "webhook-secret", Duration.ofSeconds(5));
            InitiateResult result = adapter.initiate(request("req-redirect")).join();
            assertTrue(result.accepted());
            assertNotNull(result.nextAction());
            assertEquals("redirect", result.nextAction().kind());
            assertTrue(result.nextAction().url().contains("/pay?ref=req-redirect"));
            assertTrue(result.nextAction().expiresAt().isAfter(Instant.now()));
        }
    }

    private static UUID[] seedAndExecuteUnknown(ReferenceProviderAdapter adapter, String reference)
            throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        TestDb.exec("INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 10000, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenantId, intentId);
        TestDb.exec("INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'CREATED')",
                TestDb.TEST_DB, tenantId, operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);
        ExecutionEngine engine = new ExecutionEngine(new OperationStore(TestDb.conn(TestDb.TEST_DB)));
        Outcome outcome = engine.execute(TenantContext.create(tenantId), operationId, adapter,
                request(reference)).join();
        assertEquals(OutcomeKind.UNKNOWN, outcome.kind());
        return new UUID[]{tenantId, operationId};
    }

    @Test
    void oneTestCheckoutEndToEnd() throws Exception {
        try (FakeProviderServer server = new FakeProviderServer()) {
            server.start();
            server.script("req-e2e", FakeBehaviour.AcceptThenLoseResponse);
            ReferenceProviderAdapter adapter = new ReferenceProviderAdapter(server.baseUrl(),
                    new StaticSecretSource(new String[]{"webhook-secret"},
                            new String[]{"test-webhook-secret"}),
                    "webhook-secret", Duration.ofSeconds(5));

            UUID[] ids = seedAndExecuteUnknown(adapter, "req-e2e");
            UUID tenantId = ids[0], operationId = ids[1];
            TenantContext tenant = TenantContext.create(tenantId);

            // Return endpoint: forged result parameters have no effect; verification is server-side.
            StatusResult returned = adapter.handleReturn("req-e2e").join();
            assertEquals("accepted", returned.status());

            PaymentConfirmer confirmer = new PaymentConfirmer(
                    new OperationStore(TestDb.conn(TestDb.TEST_DB)), TestDb.conn(TestDb.TEST_DB));
            String finalState = confirmer.confirm(tenant, operationId, adapter, fakeProfile(),
                    Money.of(10000, "NGN")).join();
            assertEquals("SUCCEEDED", finalState);
        }
    }

    @Test
    void amountOrCurrencyMismatchHoldsTheOperation() throws Exception {
        try (FakeProviderServer server = new FakeProviderServer()) {
            server.start();
            server.script("req-mismatch", FakeBehaviour.AcceptThenLoseResponse);
            ReferenceProviderAdapter adapter = new ReferenceProviderAdapter(server.baseUrl(),
                    new StaticSecretSource(new String[]{"webhook-secret"},
                            new String[]{"test-webhook-secret"}),
                    "webhook-secret", Duration.ofSeconds(5));

            UUID[] ids = seedAndExecuteUnknown(adapter, "req-mismatch");
            UUID tenantId = ids[0], operationId = ids[1];
            PaymentConfirmer confirmer = new PaymentConfirmer(
                    new OperationStore(TestDb.conn(TestDb.TEST_DB)), TestDb.conn(TestDb.TEST_DB));

            // Server reports 10000 NGN; we expected 9999 -> mismatch -> held.
            String finalState = confirmer.confirm(TenantContext.create(tenantId), operationId,
                    adapter, fakeProfile(), Money.of(9999, "NGN")).join();
            assertEquals("QUARANTINED", finalState);

            var state = new OperationStore(TestDb.conn(TestDb.TEST_DB))
                    .getOperationState(TenantContext.create(tenantId), operationId).join();
            assertEquals("QUARANTINED", state.executionState());
        }
    }
}
