package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.money.Money;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.testing.FakeBehaviour;
import dev.payvouch.testing.FakeProvider;
import dev.payvouch.testing.FakeWebhookVerifier;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.6-S3-U/I/S: minimal outbox, audit events and operational signals. */
class OutboxTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static final class CrashOnceHandler implements OutboxHandler {
        int effects;
        boolean crashed;
        final List<String> eventTypes = new ArrayList<>();

        @Override
        public CompletableFuture<Void> handle(OutboxEvent evt) {
            if (!crashed) {
                crashed = true;
                return CompletableFuture.failedFuture(new IllegalStateException("handler crash"));
            }
            effects++;
            eventTypes.add(evt.eventType());
            return CompletableFuture.completedFuture(null);
        }
    }

    private record Seed(UUID tenantId, UUID operationId) { }

    private static Seed seedAndComplete() throws Exception {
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
        ExecutionEngine engine = new ExecutionEngine(new OperationStore(TestDb.conn(TestDb.TEST_DB)));
        InitiateRequest request = new InitiateRequest("req-outbox", Money.of(10000, "NGN"),
                "payer", "payee", "order-1", List.of("card"), null);
        engine.execute(TenantContext.create(tenantId), operationId, fake, request).join();
        return new Seed(tenantId, operationId);
    }

    @Test
    void c010HandlerCrashDoesNotLoseTheOutcome() throws Exception {
        Seed seed = seedAndComplete();
        OutboxDispatcher dispatcher = new OutboxDispatcher(TestDb.conn(TestDb.TEST_DB));
        CrashOnceHandler handler = new CrashOnceHandler();

        // First dispatch: handler crashes -> nothing marked dispatched.
        assertThrows(CompletionException.class,
                () -> dispatcher.dispatchPending(handler, 100, seed.tenantId()).join());
        assertEquals(0, handler.effects);

        // Restart: pending events are delivered.
        int delivered = dispatcher.dispatchPending(handler, 100, seed.tenantId()).join();
        assertTrue(delivered >= 1);
        assertTrue(handler.eventTypes.contains("confirmed_success"));

        // Duplicates have no second effect.
        int again = dispatcher.dispatchPending(handler, 100, seed.tenantId()).join();
        assertEquals(0, again);
        int effectsAfter = handler.effects;
        dispatcher.dispatchPending(handler, 100, seed.tenantId()).join();
        assertEquals(effectsAfter, handler.effects);
    }

    @Test
    void smokeSeeAnEventDelivered() throws Exception {
        Seed seed = seedAndComplete();
        OutboxDispatcher dispatcher = new OutboxDispatcher(TestDb.conn(TestDb.TEST_DB));
        CrashOnceHandler handler = new CrashOnceHandler();
        handler.crashed = true; // skip crash
        int delivered = dispatcher.dispatchPending(handler, 100, seed.tenantId()).join();
        assertTrue(delivered >= 1);
        assertTrue(handler.eventTypes.contains("dispatch"));
        assertTrue(handler.eventTypes.contains("confirmed_success"));
    }

    @Test
    void operationalSignalsUnknownAgeDuplicatesAndWebhookLag() throws Exception {
        // Unknown operation for age signal.
        FakeProvider fake = new FakeProvider();
        fake.script("req-sig", FakeBehaviour.LoseResponse);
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
        ExecutionEngine engine = new ExecutionEngine(new OperationStore(TestDb.conn(TestDb.TEST_DB)));
        InitiateRequest request = new InitiateRequest("req-sig", Money.of(10000, "NGN"),
                "payer", "payee", "order-1", List.of("card"), null);
        engine.execute(TenantContext.create(tenantId), operationId, fake, request).join();

        // Duplicate webhook for duplicate count + lag.
        FakeWebhookVerifier verifier = new FakeWebhookVerifier("test-webhook-secret");
        WebhookInbox inbox = new WebhookInbox(TestDb.conn(TestDb.TEST_DB),
                new OperationStore(TestDb.conn(TestDb.TEST_DB)));
        byte[] body = "{\"eventId\":\"evt-sig\",\"reference\":\"req-sig\"}"
                .getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = Map.of(FakeWebhookVerifier.SIGNATURE_HEADER, verifier.sign(body));
        inbox.receive(TenantContext.create(tenantId), "fake", body, headers, verifier).join();
        inbox.receive(TenantContext.create(tenantId), "fake", body, headers, verifier).join();

        OperationalSignals signals = new OperationalSignalSource(TestDb.conn(TestDb.TEST_DB)).get().join();
        assertNotNull(signals.oldestUnknownAge());
        assertTrue(!signals.oldestUnknownAge().isNegative());
        assertTrue(signals.duplicateWebhookCount() >= 1);
        assertNotNull(signals.webhookLag());
    }
}
