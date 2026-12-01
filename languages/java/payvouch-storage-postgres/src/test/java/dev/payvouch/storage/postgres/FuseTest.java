package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.storage.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.9-S1-U/I/S: Money-Flow Fuse, first version. */
class FuseTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static TenantContext seedTenant() throws Exception {
        UUID tenantId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        return TenantContext.create(tenantId);
    }

    private static FuseStore store() {
        return new FuseStore(TestDb.conn(TestDb.TEST_DB));
    }

    @Test
    void thresholdTestsTripFuse() throws Exception {
        TenantContext tenant = seedTenant();
        FuseStore store = store();
        FuseLimits limits = new FuseLimits(1000, 100, 60);

        assertTrue(store.tryReserve(tenant, "paystack", "OUTBOUND", 500, limits).join());
        assertTrue(store.tryReserve(tenant, "paystack", "OUTBOUND", 500, limits).join());
        // Third would exceed total limit (1500 > 1000) → trips.
        assertFalse(store.tryReserve(tenant, "paystack", "OUTBOUND", 100, limits).join());
        assertEquals("TRIPPED", store.getState(tenant, "paystack", "OUTBOUND").join());
    }

    @Test
    void concurrentDrainStopsAtBound() throws Exception {
        TenantContext tenant = seedTenant();
        FuseStore store = store();
        FuseLimits limits = new FuseLimits(1000, 10000, 60);

        // 100 concurrent reservations of 100 each on a total limit of 1000: at most 10 succeed.
        List<CompletableFuture<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tasks.add(CompletableFuture.supplyAsync(() ->
                    store.tryReserve(tenant, "paystack", "OUTBOUND", 100, limits).join()));
        }
        AtomicInteger succeeded = new AtomicInteger();
        for (CompletableFuture<Boolean> t : tasks) {
            if (t.join()) succeeded.incrementAndGet();
        }
        assertEquals(10, succeeded.get());
        assertEquals("TRIPPED", store.getState(tenant, "paystack", "OUTBOUND").join());
    }

    @Test
    void tripAndResetSmoke() throws Exception {
        TenantContext tenant = seedTenant();
        FuseStore store = store();
        FuseLimits limits = new FuseLimits(100, 1000, 60);

        assertTrue(store.tryReserve(tenant, "paystack", "OUTBOUND", 100, limits).join());
        assertFalse(store.tryReserve(tenant, "paystack", "OUTBOUND", 1, limits).join()); // trips
        assertEquals("TRIPPED", store.getState(tenant, "paystack", "OUTBOUND").join());

        // Reset requires a named role.
        assertTrue(store.reset(tenant, "paystack", "OUTBOUND", "finance-admin", "manual review").join());
        assertEquals("ACTIVE", store.getState(tenant, "paystack", "OUTBOUND").join());
    }

    @Test
    void resetRequiresNamedRole() throws Exception {
        TenantContext tenant = seedTenant();
        FuseStore store = store();
        assertThrows(CompletionException.class,
                () -> store.reset(tenant, "paystack", "OUTBOUND", "", "reason").join());
    }
}
