package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.ledger.AccountKind;
import dev.payvouch.core.ledger.LedgerAccount;
import dev.payvouch.core.ledger.LedgerJournal;
import dev.payvouch.core.ledger.LedgerLine;
import dev.payvouch.core.storage.TenantContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.5-S1-U/I/S: balances, holds and double-spend protection. */
class BalanceTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private record Seed(TenantContext tenant, UUID accountId) { }

    private static Seed seed(long settled) throws Exception {
        TenantContext tenant = TestDb.seedTenant();
        UUID accountId = UUID.randomUUID();
        UUID revenueId = UUID.randomUUID();
        String conn = TestDb.conn(TestDb.TEST_DB);
        LedgerStore ledger = new LedgerStore(conn);
        ledger.ensureAccount(tenant, new LedgerAccount(accountId, tenant.tenantId(), AccountKind.ASSET, "NGN")).join();
        ledger.ensureAccount(tenant, new LedgerAccount(revenueId, tenant.tenantId(), AccountKind.REVENUE, "NGN")).join();
        ledger.post(tenant, new LedgerJournal(UUID.randomUUID(), tenant.tenantId(),
                "seed-" + UUID.randomUUID().toString().replace("-", ""), "seed", null,
                List.of(
                        new LedgerLine(accountId, 1, settled, "NGN"),
                        new LedgerLine(revenueId, 2, -settled, "NGN")))).join();
        return new Seed(tenant, accountId);
    }

    @Test
    void holdAndReleaseSmoke() throws Exception {
        Seed seed = seed(100000);
        BalanceStore store = new BalanceStore(TestDb.conn(TestDb.TEST_DB));
        store.rebuild(seed.tenant(), seed.accountId(), "NGN").join();

        UUID holdId = store.hold(seed.tenant(), seed.accountId(), 10000, "NGN", null, Duration.ofMinutes(5)).join();
        assertNotNull(holdId);
        BalanceProjection during = store.get(seed.tenant(), seed.accountId(), "NGN").join();
        assertEquals(100000 - 10000, during.available());

        assertTrue(store.release(seed.tenant(), holdId).join());
        BalanceProjection after = store.get(seed.tenant(), seed.accountId(), "NGN").join();
        assertEquals(100000, after.available());
    }

    @Test
    void concurrentWithdrawalsNeverOverdraw() throws Exception {
        Seed seed = seed(1000);
        BalanceStore store = new BalanceStore(TestDb.conn(TestDb.TEST_DB));
        store.rebuild(seed.tenant(), seed.accountId(), "NGN").join();

        // 100 concurrent holds of 100 each on a balance of 1000: at most 10 succeed.
        List<CompletableFuture<UUID>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tasks.add(store.hold(seed.tenant(), seed.accountId(), 100, "NGN", null, Duration.ofMinutes(5)));
        }
        long succeeded = tasks.stream().map(CompletableFuture::join).filter(Objects::nonNull).count();
        assertEquals(10, succeeded);

        BalanceProjection balance = store.get(seed.tenant(), seed.accountId(), "NGN").join();
        assertEquals(0, balance.available());
    }

    @Test
    void projectionsRebuildFromJournal() throws Exception {
        Seed seed = seed(5000);
        BalanceStore store = new BalanceStore(TestDb.conn(TestDb.TEST_DB));
        store.rebuild(seed.tenant(), seed.accountId(), "NGN").join();
        BalanceProjection before = store.get(seed.tenant(), seed.accountId(), "NGN").join();
        assertEquals(5000, before.settled());
        assertEquals(5000, before.available());
    }

    @Test
    void unknownKeepsItsHold() throws Exception {
        Seed seed = seed(100000);
        UUID operationId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 10000, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, seed.tenant().tenantId(), intentId);
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'UNKNOWN')",
                TestDb.TEST_DB, seed.tenant().tenantId(), operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);

        BalanceStore store = new BalanceStore(TestDb.conn(TestDb.TEST_DB));
        store.rebuild(seed.tenant(), seed.accountId(), "NGN").join();
        UUID holdId = store.hold(seed.tenant(), seed.accountId(), 10000, "NGN", operationId, Duration.ofMinutes(5)).join();
        assertNotNull(holdId);

        // RelFalse s refused while the operation is UNKNOWN.
        assertTrue(!store.release(seed.tenant(), holdId).join());
        BalanceProjection balance = store.get(seed.tenant(), seed.accountId(), "NGN").join();
        assertEquals(100000 - 10000, balance.available());
    }

    @Test
    void captureSettlesHold() throws Exception {
        Seed seed = seed(100000);
        BalanceStore store = new BalanceStore(TestDb.conn(TestDb.TEST_DB));
        store.rebuild(seed.tenant(), seed.accountId(), "NGN").join();
        UUID holdId = store.hold(seed.tenant(), seed.accountId(), 10000, "NGN", null, Duration.ofMinutes(5)).join();
        assertTrue(store.capture(seed.tenant(), holdId).join());
        BalanceProjection balance = store.get(seed.tenant(), seed.accountId(), "NGN").join();
        assertEquals(0, balance.reserved());
        assertEquals(100000, balance.settled()); // settled is ledger-derived
    }
}
