package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.storage.TenantContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.9-S2-U/I/S: uncertainty-aware budget, first version. */
class BudgetTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private record Seed(TenantContext tenant, UUID budgetId) { }

    private static Seed seedBudget(long limit) throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID budgetId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        BudgetStore store = new BudgetStore(TestDb.conn(TestDb.TEST_DB));
        store.createBudget(TenantContext.create(tenantId), budgetId, limit, "NGN",
                Duration.ofHours(1)).join();
        return new Seed(TenantContext.create(tenantId), budgetId);
    }

    private static UUID seedOperation(TenantContext tenant) throws Exception {
        UUID operationId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 1, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenant.tenantId(), intentId);
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'CREATED')",
                TestDb.TEST_DB, tenant.tenantId(), operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);
        return operationId;
    }

    private static BudgetStore store() {
        return new BudgetStore(TestDb.conn(TestDb.TEST_DB));
    }

    @Test
    void concurrentReservationsNeverExceedLimit() throws Exception {
        Seed seed = seedBudget(1000);
        BudgetStore store = store();
        List<CompletableFuture<UUID>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tasks.add(CompletableFuture.supplyAsync(() -> {
                try {
                    UUID opId = seedOperation(seed.tenant());
                    return store.reserve(seed.tenant(), seed.budgetId(), opId, 100).join();
                } catch (Exception e) {
                    throw new CompletionException(e);
                }
            }));
        }
        AtomicInteger nonNull = new AtomicInteger();
        for (CompletableFuture<UUID> t : tasks) {
            if (t.join() != null) nonNull.incrementAndGet();
        }
        assertEquals(10, nonNull.get());
        assertEquals(0, store.getRemaining(seed.tenant(), seed.budgetId()).join());
    }

    @Test
    void unknownKeepsConsumingLimit() throws Exception {
        Seed seed = seedBudget(1000);
        BudgetStore store = store();
        UUID opId = seedOperation(seed.tenant());
        UUID reservationId = store.reserve(seed.tenant(), seed.budgetId(), opId, 1000).join();
        assertNotNull(reservationId);

        // Timeout → UNKNOWN. Still consumes the limit.
        store.markUnknown(seed.tenant(), reservationId).join();
        assertEquals(0, store.getRemaining(seed.tenant(), seed.budgetId()).join());

        // A new reservation fails.
        UUID opId2 = seedOperation(seed.tenant());
        assertNull(store.reserve(seed.tenant(), seed.budgetId(), opId2, 1).join());
    }

    @Test
    void exhaustSmallBudgetSmoke() throws Exception {
        Seed seed = seedBudget(100);
        BudgetStore store = store();
        UUID opId = seedOperation(seed.tenant());
        UUID reservationId = store.reserve(seed.tenant(), seed.budgetId(), opId, 100).join();
        assertNotNull(reservationId);
        assertEquals(0, store.getRemaining(seed.tenant(), seed.budgetId()).join());

        // Release with proof frees the budget.
        assertTrue(store.release(seed.tenant(), reservationId, "provider confirmed rejection").join());
        assertEquals(100, store.getRemaining(seed.tenant(), seed.budgetId()).join());
    }

    @Test
    void releaseRequiresProof() throws Exception {
        Seed seed = seedBudget(100);
        BudgetStore store = store();
        UUID opId = seedOperation(seed.tenant());
        UUID reservationId = store.reserve(seed.tenant(), seed.budgetId(), opId, 100).join();
        assertNotNull(reservationId);
        assertThrows(CompletionException.class,
                () -> store.release(seed.tenant(), reservationId, "").join());
    }
}
