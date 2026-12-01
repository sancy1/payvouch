package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.execution.Outcome;
import dev.payvouch.core.execution.OutcomeKind;
import dev.payvouch.core.money.Money;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.InitiateResult;
import dev.payvouch.core.providers.NextAction;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderCapabilities;
import dev.payvouch.core.providers.ProviderError;
import dev.payvouch.core.providers.ProviderErrorKind;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.providers.StatusResult;
import dev.payvouch.core.providers.WebhookVerification;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.testing.FakeBehaviour;
import dev.payvouch.testing.FakeProvider;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.5-S2-U/I/S: execute once, typed outcomes, minimal timeouts. */
class ExecutionEngineTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private record Seed(UUID tenantId, UUID operationId, UUID intentId) { }

    private static Seed seedOperation() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 100, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenantId, intentId);
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'CREATED')",
                TestDb.TEST_DB, tenantId, operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);
        return new Seed(tenantId, operationId, intentId);
    }

    private static InitiateRequest request(String reference) {
        return new InitiateRequest(reference, Money.of(10000, "NGN"),
                "payer", "payee", "order-1", List.of("card"), null);
    }

    private static ExecutionEngine engine() {
        return new ExecutionEngine(new OperationStore(TestDb.conn(TestDb.TEST_DB)));
    }

    private static OperationStore.OperationState state(UUID tenantId, UUID operationId) throws Exception {
        return new OperationStore(TestDb.conn(TestDb.TEST_DB))
                .getOperationState(TenantContext.create(tenantId), operationId).join();
    }

    @Test
    void unknownHasNoRetryMethod() {
        for (Method m : Outcome.class.getMethods()) {
            assertFalse(m.getName().toLowerCase().contains("retry"),
                    "Outcome must not expose retry: " + m.getName());
        }
        assertEquals(OutcomeKind.UNKNOWN, Outcome.unknown().kind());
    }

    @Test
    void acceptedMapsToSucceededWithOneCall() throws Exception {
        Seed seed = seedOperation();
        FakeProvider fake = new FakeProvider();
        Outcome outcome = engine().execute(TenantContext.create(seed.tenantId()), seed.operationId(),
                fake, request("req-ok")).join();
        assertEquals(OutcomeKind.SUCCEEDED, outcome.kind());
        assertEquals(1, fake.callCount());
        assertEquals("SUCCEEDED", state(seed.tenantId(), seed.operationId()).executionState());
    }

    @Test
    void rejectedMapsToRejected() throws Exception {
        Seed seed = seedOperation();
        FakeProvider fake = new FakeProvider();
        fake.script("req-no", FakeBehaviour.Reject);
        Outcome outcome = engine().execute(TenantContext.create(seed.tenantId()), seed.operationId(),
                fake, request("req-no")).join();
        assertEquals(OutcomeKind.REJECTED, outcome.kind());
        assertEquals(1, fake.callCount());
    }

    @Test
    void timeoutNeverBecomesFailureAndNoHiddenRetry() throws Exception {
        Seed seed = seedOperation();
        FakeProvider fake = new FakeProvider();
        fake.script("req-slow", FakeBehaviour.Delay);
        Outcome outcome = engine().execute(TenantContext.create(seed.tenantId()), seed.operationId(),
                fake, request("req-slow"), Duration.ofMillis(200)).join();
        assertEquals(OutcomeKind.UNKNOWN, outcome.kind());
        assertEquals(1, fake.callCount()); // no automatic retry
        assertEquals("UNKNOWN", state(seed.tenantId(), seed.operationId()).executionState());
    }

    @Test
    void lostResponseIsUnknownSmoke() throws Exception {
        Seed seed = seedOperation();
        FakeProvider fake = new FakeProvider();
        fake.script("req-lost", FakeBehaviour.AcceptThenLoseResponse);
        Outcome outcome = engine().execute(TenantContext.create(seed.tenantId()), seed.operationId(),
                fake, request("req-lost")).join();
        assertEquals(OutcomeKind.UNKNOWN, outcome.kind());
        assertEquals(1, fake.callCount());
    }

    @Test
    void concurrentExecuteCallsDispatchExactlyOnce() throws Exception {
        Seed seed = seedOperation();
        FakeProvider fake = new FakeProvider();
        TenantContext tenant = TenantContext.create(seed.tenantId());
        ExecutionEngine engine = engine();

        AtomicInteger ok = new AtomicInteger();
        List<CompletableFuture<String>> tasks = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tasks.add(CompletableFuture.supplyAsync(() -> {
                try {
                    engine.execute(tenant, seed.operationId(), fake, request("req-conc")).join();
                    return "ok";
                } catch (Exception e) {
                    return "blocked";
                }
            }));
        }
        tasks.forEach(f -> { if ("ok".equals(f.join())) ok.incrementAndGet(); });
        assertEquals(1, ok.get());
        assertEquals(1, fake.callCount());
    }

    @Test
    void secondExecuteAfterCompletionIsRefused() throws Exception {
        Seed seed = seedOperation();
        FakeProvider fake = new FakeProvider();
        TenantContext tenant = TenantContext.create(seed.tenantId());
        ExecutionEngine engine = engine();
        engine.execute(tenant, seed.operationId(), fake, request("req-1")).join();
        assertThrows(CompletionException.class,
                () -> engine.execute(tenant, seed.operationId(), fake, request("req-1")).join());
        assertEquals(1, fake.callCount());
    }

    /** Adapter stub that accepts with a redirect NextAction (Paystack-style checkout). */
    private static final class RedirectAdapter implements ProviderAdapter {
        @Override public String providerId() { return "redirect-fake"; }
        @Override public ProviderCapabilities capabilities() { return new ProviderCapabilities(true, true, true); }
        @Override public CompletableFuture<InitiateResult> initiate(InitiateRequest request) {
            return CompletableFuture.completedFuture(InitiateResult.ok("ref-" + request.providerRequestRef(),
                    new NextAction("redirect", "https://checkout.example/pay",
                            Instant.now().plusSeconds(1800))));
        }
        @Override public CompletableFuture<StatusResult> queryStatus(String providerRequestRef) {
            return CompletableFuture.completedFuture(
                    new StatusResult("accepted", providerRequestRef, null));
        }
        @Override public CompletableFuture<WebhookVerification> verifyWebhook(byte[] rawBody, Map<String, String> headers) {
            return CompletableFuture.completedFuture(WebhookVerification.ok("charge.success"));
        }
    }

    @Test
    void redirectAcceptGoesToActionRequiredNotSucceeded() throws Exception {
        // Sandbox finding 2026-11-29: Paystack initialize "accepted" means checkout created,
        // payment pending. Must NOT mark SUCCEEDED (lifecycle: provider_requires_action).
        Seed seed = seedOperation();
        Outcome outcome = engine().execute(TenantContext.create(seed.tenantId()), seed.operationId(),
                new RedirectAdapter(), request("req-redir")).join();

        assertEquals(OutcomeKind.UNKNOWN, outcome.kind()); // final outcome still open
        assertNotNull(outcome.nextAction());
        assertEquals("ACTION_REQUIRED", state(seed.tenantId(), seed.operationId()).executionState());
    }

    /** Redirect adapter whose status query stays inconclusive ("unknown"). */
    private static final class InconclusiveAdapter implements ProviderAdapter {
        @Override public String providerId() { return "inconclusive-fake"; }
        @Override public ProviderCapabilities capabilities() { return new ProviderCapabilities(true, true, true); }
        @Override public CompletableFuture<InitiateResult> initiate(InitiateRequest request) {
            return CompletableFuture.completedFuture(InitiateResult.ok("ref-" + request.providerRequestRef(),
                    new NextAction("redirect", "https://checkout.example/pay",
                            Instant.now().plusSeconds(1800))));
        }
        @Override public CompletableFuture<StatusResult> queryStatus(String providerRequestRef) {
            return CompletableFuture.completedFuture(new StatusResult("unknown", null,
                    new ProviderError(ProviderErrorKind.UNKNOWN, null, "still pending")));
        }
        @Override public CompletableFuture<WebhookVerification> verifyWebhook(byte[] rawBody, Map<String, String> headers) {
            return CompletableFuture.completedFuture(WebhookVerification.ok("charge.success"));
        }
    }

    @Test
    void actionRequiredExpiresToUnknownWhenIntentExpired() throws Exception {
        // Lifecycle: ACTION_REQUIRED --action_expired--> UNKNOWN (expiry is not proof of non-payment).
        Seed seed = seedOperation();
        TestDb.exec("UPDATE payment_intent SET expires_at = now() - interval '1 hour' WHERE tenant_id=? AND intent_id=?",
                TestDb.TEST_DB, seed.tenantId(), seed.intentId());

        TenantContext tenant = TenantContext.create(seed.tenantId());
        engine().execute(tenant, seed.operationId(), new InconclusiveAdapter(), request("req-exp")).join();

        OutcomeResolver resolver = new OutcomeResolver(new OperationStore(TestDb.conn(TestDb.TEST_DB)),
                TestDb.conn(TestDb.TEST_DB));
        ProviderProfile profile = new ProviderProfile("inconclusive-fake", 1, false, false, Map.of());
        String result = resolver.resolve(tenant, seed.operationId(), new InconclusiveAdapter(), profile).join();

        assertEquals("UNKNOWN", result);
        assertEquals("UNKNOWN", state(seed.tenantId(), seed.operationId()).executionState());
    }

    @Test
    void actionRequiredResolvesToSucceededOnConfirmedStatus() throws Exception {
        Seed seed = seedOperation();
        TenantContext tenant = TenantContext.create(seed.tenantId());
        engine().execute(tenant, seed.operationId(), new RedirectAdapter(), request("req-redir2")).join();

        OutcomeResolver resolver = new OutcomeResolver(new OperationStore(TestDb.conn(TestDb.TEST_DB)),
                TestDb.conn(TestDb.TEST_DB));
        ProviderProfile profile = new ProviderProfile("redirect-fake", 1, false, false, Map.of());
        String result = resolver.resolve(tenant, seed.operationId(), new RedirectAdapter(), profile).join();

        assertEquals("SUCCEEDED", result);
        assertEquals("SUCCEEDED", state(seed.tenantId(), seed.operationId()).executionState());
    }
}
