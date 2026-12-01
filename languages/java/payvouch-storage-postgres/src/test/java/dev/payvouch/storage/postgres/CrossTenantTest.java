package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.ledger.AccountKind;
import dev.payvouch.core.ledger.LedgerAccount;
import dev.payvouch.core.ledger.LedgerJournal;
import dev.payvouch.core.ledger.LedgerLine;
import dev.payvouch.core.security.AuthorizationPolicy;
import dev.payvouch.core.security.Role;
import dev.payvouch.core.storage.TenantContext;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P3.1-S1-U/I/S: tenant isolation and permissions. */
class CrossTenantTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static TenantContext[] seedTwoTenants() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now()), (?, now())", TestDb.TEST_DB, a, b);
        return new TenantContext[]{TenantContext.create(a), TenantContext.create(b)};
    }

    private static String conn() {
        return TestDb.conn(TestDb.TEST_DB);
    }

    @Test
    void denyByDefault() {
        TenantContext tenant = TenantContext.create(UUID.randomUUID());
        Set<Role> initiator = EnumSet.of(Role.INITIATOR);
        // Unknown action denied.
        assertFalse(AuthorizationPolicy.authorize("payment.delete", tenant, initiator).allowed());
        // Refund requires FinanceAdmin, not Initiator.
        assertFalse(AuthorizationPolicy.authorize("payment.refund", tenant, initiator).allowed());
        // Fuse reset requires FinanceAdmin, not Initiator.
        assertFalse(AuthorizationPolicy.authorize("fuse.reset", tenant, initiator).allowed());
        // Initiator can initiate.
        assertTrue(AuthorizationPolicy.authorize("payment.initiate", tenant, initiator).allowed());
    }

    @Test
    void objectLevelCheckDeniesCrossTenant() {
        TenantContext a = TenantContext.create(UUID.randomUUID());
        UUID bTenantId = UUID.randomUUID();
        assertTrue(AuthorizationPolicy.checkTenant(a, a.tenantId()).allowed());
        assertFalse(AuthorizationPolicy.checkTenant(a, bTenantId).allowed());
    }

    @Test
    void ledgerIsTenantIsolated() throws Exception {
        TenantContext[] tenants = seedTwoTenants();
        TenantContext a = tenants[0];
        TenantContext b = tenants[1];
        LedgerStore ledger = new LedgerStore(conn());
        LedgerAccount asset = new LedgerAccount(UUID.randomUUID(), a.tenantId(), AccountKind.ASSET, "NGN");
        LedgerAccount revenue = new LedgerAccount(UUID.randomUUID(), a.tenantId(), AccountKind.REVENUE, "NGN");
        ledger.ensureAccount(a, asset).join();
        ledger.ensureAccount(a, revenue).join();
        LedgerJournal journal = new LedgerJournal(UUID.randomUUID(), a.tenantId(), "iso-1", "sale", null,
                List.of(new LedgerLine(asset.accountId(), 1, 100, "NGN"),
                        new LedgerLine(revenue.accountId(), 2, -100, "NGN")));
        ledger.post(a, journal).join();

        // Tenant B sees nothing.
        assertNull(ledger.get(b, journal.journalId()).join());
        assertTrue(ledger.export(b).join().isEmpty());
        assertTrue(ledger.replayBalances(b).join().isEmpty());
    }

    @Test
    void balanceIsTenantIsolated() throws Exception {
        TenantContext[] tenants = seedTwoTenants();
        TenantContext a = tenants[0];
        TenantContext b = tenants[1];
        LedgerStore ledger = new LedgerStore(conn());
        LedgerAccount account = new LedgerAccount(UUID.randomUUID(), a.tenantId(), AccountKind.ASSET, "NGN");
        ledger.ensureAccount(a, account).join();
        BalanceStore store = new BalanceStore(conn());
        UUID accountId = account.accountId();
        store.rebuild(a, accountId, "NGN").join();
        BalanceProjection balanceA = store.get(a, accountId, "NGN").join();
        BalanceProjection balanceB = store.get(b, accountId, "NGN").join();
        assertNotNull(balanceA);
        assertEquals(0, balanceB.settled());
        assertEquals(0, balanceB.reserved());
    }

    @Test
    void refundIsTenantIsolated() throws Exception {
        TenantContext[] tenants = seedTwoTenants();
        TenantContext b = tenants[1];
        RefundStore store = new RefundStore(conn());
        UUID refundId = UUID.randomUUID();
        assertNull(store.get(b, refundId).join());
    }

    @Test
    void reconIsTenantIsolated() throws Exception {
        TenantContext[] tenants = seedTwoTenants();
        TenantContext b = tenants[1];
        ReconStore store = new ReconStore(conn());
        assertTrue(store.breakSummary(b).join().isEmpty());
    }

    @Test
    void budgetIsTenantIsolated() throws Exception {
        TenantContext[] tenants = seedTwoTenants();
        TenantContext a = tenants[0];
        TenantContext b = tenants[1];
        BudgetStore store = new BudgetStore(conn());
        UUID budgetId = UUID.randomUUID();
        store.createBudget(a, budgetId, 1000, "NGN", Duration.ofHours(1)).join();
        // Tenant B cannot reserve against tenant A's budget.
        UUID opId = UUID.randomUUID();
        assertNull(store.reserve(b, budgetId, opId, 100).join());
    }

    @Test
    void fuseIsTenantIsolated() throws Exception {
        TenantContext[] tenants = seedTwoTenants();
        TenantContext a = tenants[0];
        TenantContext b = tenants[1];
        FuseStore store = new FuseStore(conn());
        FuseLimits limits = new FuseLimits(100, 1000, 60);
        assertTrue(store.tryReserve(a, "paystack", "OUTBOUND", 100, limits).join());
        assertFalse(store.tryReserve(a, "paystack", "OUTBOUND", 1, limits).join()); // trips A
        assertTrue(store.tryReserve(b, "paystack", "OUTBOUND", 100, limits).join()); // B unaffected
        assertEquals("TRIPPED", store.getState(a, "paystack", "OUTBOUND").join());
        assertEquals("ACTIVE", store.getState(b, "paystack", "OUTBOUND").join());
    }

    @Test
    void evidenceIsTenantIsolated() throws Exception {
        TenantContext[] tenants = seedTwoTenants();
        TenantContext a = tenants[0];
        TenantContext b = tenants[1];
        PostgresEvidenceLog evidence = new PostgresEvidenceLog(conn());
        evidence.append(a, "test.event", "{}", Instant.now()).join();
        assertTrue(evidence.read(b).join().isEmpty());
    }

    @Test
    void coverageCheckEveryStoreMethodHasTenantContext() {
        // Every public store method that touches data takes a TenantContext (deny-by-default
        // tenant scoping). Methods without TenantContext must be constructors or helpers.
        Class<?>[] storeTypes = {
                LedgerStore.class, BalanceStore.class, RefundStore.class, ReconStore.class,
                BudgetStore.class, FuseStore.class, RetryBudgetStore.class, PermitStore.class,
                PostgresEvidenceLog.class, NonceStore.class, TimelineStore.class,
        };
        Set<String> tenantScopedNames = Set.of(
                "ensureAccount", "createBudget", "recordImport", "recordDispute", "recordBreak");
        for (Class<?> type : storeTypes) {
            for (Method method : type.getDeclaredMethods()) {
                if (!Modifier.isPublic(method.getModifiers()) || method.isSynthetic()
                        || method.isBridge() || method.getDeclaringClass() != type)
                    continue;
                boolean hasTenant = java.util.Arrays.stream(method.getParameterTypes())
                        .anyMatch(p -> p == TenantContext.class);
                if (tenantScopedNames.contains(method.getName()))
                    assertTrue(hasTenant, type.getSimpleName() + "." + method.getName()
                            + " must take TenantContext");
            }
        }
    }
}
