package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.ExecutionState;
import dev.payvouch.core.execution.OutcomeKind;
import dev.payvouch.core.intents.PaymentIntent;
import dev.payvouch.core.money.Money;
import dev.payvouch.core.operations.Operation;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.providers.ReferenceProviderAdapter;
import dev.payvouch.testing.FakeProviderServer;
import dev.payvouch.testing.StaticSecretSource;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.6-S4-U/I/S: facade, integration and sample shop. */
class FacadeTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static TenantContext seedTenant() throws Exception {
        UUID tenantId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        return TenantContext.create(tenantId);
    }

    private static PaymentIntent intent(UUID tenantId, long amount, String purpose) {
        return PaymentIntent.create(tenantId, Money.of(amount, "NGN"), "payer-1", "shop-1",
                purpose, List.of("card"), null, null, Map.of());
    }

    @Test
    void facadeHasNoRefundRetryOrStateSetters() {
        List<String> methods = java.util.Arrays.stream(PayVouchFacade.class.getDeclaredMethods())
                .map(Method::getName).toList();
        assertTrue(methods.stream().noneMatch(m -> m.toLowerCase().contains("refund")));
        assertTrue(methods.stream().noneMatch(m -> m.toLowerCase().contains("retry")));
        assertTrue(methods.stream().noneMatch(m -> m.toLowerCase().contains("set")));
        assertTrue(methods.contains("charge"));
        assertTrue(methods.contains("getStatus"));
        assertTrue(methods.contains("resolve"));
    }

    @Test
    void sampleEndToEndWithFakeAndTestMode() throws Exception {
        try (FakeProviderServer server = new FakeProviderServer()) {
            server.start();
            ReferenceProviderAdapter adapter = new ReferenceProviderAdapter(server.baseUrl(),
                    new StaticSecretSource(Map.of("webhook-secret", "test-webhook-secret")));
            PayVouchFacade facade = new PayVouchFacade(TestDb.conn(TestDb.TEST_DB));
            TenantContext tenant = seedTenant();

            PaymentIntent intent = intent(tenant.tenantId(), 10000, "order-42");
            ChargeResult result = facade.charge(tenant, "order-42", intent, adapter).join();
            assertEquals(OutcomeKind.SUCCEEDED, result.outcome());
            assertTrue(result.publicRef().startsWith("pv-"));

            // Same idempotency key + same intent -> replay, same public ref.
            ChargeResult replay = facade.charge(tenant, "order-42", intent, adapter).join();
            assertEquals(result.publicRef(), replay.publicRef());
            assertEquals(result.operationId(), replay.operationId());

            // Status read.
            Operation status = facade.getStatus(tenant, result.publicRef()).join();
            assertNotNull(status);
            assertEquals(ExecutionState.SUCCEEDED, status.state());
        }
    }

    @Test
    void replayWithNewIntentIdReturnsSameOperation() throws Exception {
        // Regression 2026-11-29: the HTTP layer creates a fresh PaymentIntent (new intentId)
        // per request. Fingerprint must ignore generated ids or every resubmit 422s.
        try (FakeProviderServer server = new FakeProviderServer()) {
            server.start();
            ReferenceProviderAdapter adapter = new ReferenceProviderAdapter(server.baseUrl(),
                    new StaticSecretSource(Map.of("webhook-secret", "test-webhook-secret")));
            PayVouchFacade facade = new PayVouchFacade(TestDb.conn(TestDb.TEST_DB));
            TenantContext tenant = seedTenant();

            ChargeResult first = facade.charge(tenant, "order-replay",
                    intent(tenant.tenantId(), 10000, "order-replay"), adapter).join();
            ChargeResult second = facade.charge(tenant, "order-replay",
                    intent(tenant.tenantId(), 10000, "order-replay"), adapter).join();

            assertEquals(first.publicRef(), second.publicRef());
            assertEquals(first.operationId(), second.operationId());
        }
    }

    @Test
    void sameKeyDifferentIntentIsRefused() throws Exception {
        try (FakeProviderServer server = new FakeProviderServer()) {
            server.start();
            ReferenceProviderAdapter adapter = new ReferenceProviderAdapter(server.baseUrl(),
                    new StaticSecretSource(Map.of("webhook-secret", "test-webhook-secret")));
            PayVouchFacade facade = new PayVouchFacade(TestDb.conn(TestDb.TEST_DB));
            TenantContext tenant = seedTenant();

            facade.charge(tenant, "order-1",
                    intent(tenant.tenantId(), 10000, "order-1"), adapter).join();

            assertThrows(CompletionException.class, () -> facade.charge(tenant, "order-1",
                    intent(tenant.tenantId(), 20000, "order-2"), adapter).join());
        }
    }
}
