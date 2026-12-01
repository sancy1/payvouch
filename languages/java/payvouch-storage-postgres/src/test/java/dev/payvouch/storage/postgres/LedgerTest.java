package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.ledger.AccountKind;
import dev.payvouch.core.ledger.LedgerAccount;
import dev.payvouch.core.ledger.LedgerJournal;
import dev.payvouch.core.ledger.LedgerLine;
import dev.payvouch.core.storage.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.4-S1-U/I/S: double-entry append-only ledger. */
class LedgerTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private record Seed(TenantContext tenant, LedgerAccount asset, LedgerAccount revenue) { }

    private static Seed seed() throws Exception {
        UUID tenantId = UUID.randomUUID();
        LedgerAccount asset = new LedgerAccount(UUID.randomUUID(), tenantId, AccountKind.ASSET, "NGN");
        LedgerAccount revenue = new LedgerAccount(UUID.randomUUID(), tenantId, AccountKind.REVENUE, "NGN");
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        LedgerStore store = new LedgerStore(TestDb.conn(TestDb.TEST_DB));
        TenantContext tenant = TenantContext.create(tenantId);
        store.ensureAccount(tenant, asset).join();
        store.ensureAccount(tenant, revenue).join();
        return new Seed(tenant, asset, revenue);
    }

    private static LedgerJournal journal(TenantContext tenant, UUID assetId, UUID revenueId,
                                         String eventId, long assetAmount, long revenueAmount) {
        return new LedgerJournal(UUID.randomUUID(), tenant.tenantId(), eventId, "sale", null,
                List.of(
                        new LedgerLine(assetId, 1, assetAmount, "NGN"),
                        new LedgerLine(revenueId, 2, revenueAmount, "NGN")));
    }

    @Test
    void postAndReverseSmoke() throws Exception {
        Seed seed = seed();
        LedgerStore store = new LedgerStore(TestDb.conn(TestDb.TEST_DB));
        LedgerJournal journal = journal(seed.tenant(), seed.asset().accountId(), seed.revenue().accountId(),
                "evt-1", 10000, -10000);
        store.post(seed.tenant(), journal).join();

        UUID reversalId = store.reverse(seed.tenant(), journal.journalId(), "evt-1-reversal").join();
        LedgerJournal reversal = store.get(seed.tenant(), reversalId).join();
        assertNotNull(reversal);
        assertEquals(journal.journalId(), reversal.reversalOf());
        assertEquals(-10000, reversal.lines().get(0).amountMinor());

        Map<LedgerStore.AccountCurrency, Long> balances = store.replayBalances(seed.tenant()).join();
        assertEquals(0, balances.get(new LedgerStore.AccountCurrency(seed.asset().accountId(), "NGN")));
        assertEquals(0, balances.get(new LedgerStore.AccountCurrency(seed.revenue().accountId(), "NGN")));
    }

    @Test
    void unbalancedPostingIsRejected() throws Exception {
        Seed seed = seed();
        LedgerStore store = new LedgerStore(TestDb.conn(TestDb.TEST_DB));
        LedgerJournal journal = journal(seed.tenant(), seed.asset().accountId(), seed.revenue().accountId(),
                "evt-unbalanced", 10000, -5000);
        assertThrows(CompletionException.class, () -> store.post(seed.tenant(), journal).join());
    }

    @Test
    void duplicateBusinessEventIdIsRejected() throws Exception {
        Seed seed = seed();
        LedgerStore store = new LedgerStore(TestDb.conn(TestDb.TEST_DB));
        java.util.function.Supplier<LedgerJournal> make = () -> journal(seed.tenant(),
                seed.asset().accountId(), seed.revenue().accountId(), "evt-dup", 100, -100);
        store.post(seed.tenant(), make.get()).join();
        assertThrows(CompletionException.class, () -> store.post(seed.tenant(), make.get()).join());
    }

    @Test
    void replayReproducesBalances() throws Exception {
        Seed seed = seed();
        LedgerStore store = new LedgerStore(TestDb.conn(TestDb.TEST_DB));
        for (int i = 0; i < 10; i++) {
            store.post(seed.tenant(), journal(seed.tenant(), seed.asset().accountId(), seed.revenue().accountId(),
                    "evt-" + i, 100 + i, -(100 + i))).join();
        }
        Map<LedgerStore.AccountCurrency, Long> balances = store.replayBalances(seed.tenant()).join();
        assertEquals(10 * 100 + 45, balances.get(new LedgerStore.AccountCurrency(seed.asset().accountId(), "NGN")));
        assertEquals(-(10 * 100 + 45), balances.get(new LedgerStore.AccountCurrency(seed.revenue().accountId(), "NGN")));
    }

    @Test
    void exportReturnsAllJournals() throws Exception {
        Seed seed = seed();
        LedgerStore store = new LedgerStore(TestDb.conn(TestDb.TEST_DB));
        store.post(seed.tenant(), journal(seed.tenant(), seed.asset().accountId(), seed.revenue().accountId(),
                "evt-a", 100, -100)).join();
        store.post(seed.tenant(), journal(seed.tenant(), seed.asset().accountId(), seed.revenue().accountId(),
                "evt-b", 200, -200)).join();
        List<LedgerJournal> export = store.export(seed.tenant()).join();
        assertEquals(2, export.size());
        for (LedgerJournal j : export) assertEquals(2, j.lines().size());
    }

    @Test
    void runtimeRoleCannotUpdateOrDelete() throws Exception {
        // The runtime role has INSERT and SELECT only on ledger tables (migration 0010).
        List<String> privileges = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(TestDb.conn(TestDb.TEST_DB));
             PreparedStatement check = connection.prepareStatement(
                     "SELECT privilege_type FROM information_schema.role_table_grants "
                             + "WHERE table_name='ledger_journal' AND grantee='payvouch_runtime'")) {
            try (ResultSet rs = check.executeQuery()) {
                while (rs.next()) privileges.add(rs.getString(1));
            }
        }
        assertTrue(privileges.contains("INSERT"));
        assertTrue(privileges.contains("SELECT"));
        assertFalse(privileges.contains("UPDATE"));
        assertFalse(privileges.contains("DELETE"));
    }
}
