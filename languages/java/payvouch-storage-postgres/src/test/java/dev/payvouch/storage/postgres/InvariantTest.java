package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.storage.TenantContext;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.7-S1-U/I/S: financial invariant engine. */
class InvariantTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private record Seed(TenantContext tenant, UUID operationId) { }

    private static Seed seedCaptured(long amount) throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, ?, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenantId, intentId, amount);
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'SUCCEEDED')",
                TestDb.TEST_DB, tenantId, operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);
        return new Seed(TenantContext.create(tenantId), operationId);
    }

    private static void seedRefund(TenantContext tenant, UUID originalOp, long amount, String state) throws Exception {
        UUID refundOpId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 1, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenant.tenantId(), intentId);
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'SUCCEEDED')",
                TestDb.TEST_DB, tenant.tenantId(), refundOpId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);
        TestDb.exec(
                "INSERT INTO refund (tenant_id, refund_id, operation_id, original_operation_id, amount_minor, currency, state) "
                        + "VALUES (?, ?, ?, ?, ?, 'NGN', ?)",
                TestDb.TEST_DB, tenant.tenantId(), UUID.randomUUID(), refundOpId, originalOp, amount, state);
    }

    private static InvariantVerifier verifier() {
        return new InvariantVerifier(TestDb.conn(TestDb.TEST_DB));
    }

    @Test
    void corruptedRefundFixtureIsDetected() throws Exception {
        Seed seed = seedCaptured(1000);
        // Corrupt: two refunds of 600 each on a capture of 1000.
        seedRefund(seed.tenant(), seed.operationId(), 600, "SUCCEEDED");
        seedRefund(seed.tenant(), seed.operationId(), 600, "SUCCEEDED");

        InvariantVerifier verifier = verifier();
        int opened = verifier.verify(seed.tenant()).join();
        assertEquals(1, opened);

        boolean frozen = verifier.isFrozen(seed.tenant(), "operation", seed.operationId()).join();
        assertTrue(frozen);
    }

    @Test
    void negativeBalanceFixtureIsDetected() throws Exception {
        Seed seed = seedCaptured(1000);
        UUID accountId = UUID.randomUUID();
        TestDb.exec(
                "INSERT INTO ledger_account (tenant_id, account_id, kind, currency) VALUES (?, ?, 'ASSET', 'NGN')",
                TestDb.TEST_DB, seed.tenant().tenantId(), accountId);
        TestDb.exec(
                "INSERT INTO balance_projection (tenant_id, account_id, currency, settled, pending, reserved) "
                        + "VALUES (?, ?, 'NGN', 100, 0, 200)",
                TestDb.TEST_DB, seed.tenant().tenantId(), accountId);

        InvariantVerifier verifier = verifier();
        int opened = verifier.verify(seed.tenant()).join();
        assertEquals(1, opened);
        assertTrue(verifier.isFrozen(seed.tenant(), "tenant", null).join());
    }

    @Test
    void cleanDataOpensNoCase() throws Exception {
        Seed seed = seedCaptured(1000);
        InvariantVerifier verifier = verifier();
        assertEquals(0, verifier.verify(seed.tenant()).join());
    }

    @Test
    void unfreezeIsAudited() throws Exception {
        Seed seed = seedCaptured(1000);
        seedRefund(seed.tenant(), seed.operationId(), 600, "SUCCEEDED");
        seedRefund(seed.tenant(), seed.operationId(), 600, "SUCCEEDED");

        InvariantVerifier verifier = verifier();
        verifier.verify(seed.tenant()).join();

        // Find the freeze id.
        UUID freezeId = TestDb.queryUuid(
                "SELECT freeze_id FROM flow_freeze WHERE tenant_id=? AND state='ACTIVE' LIMIT 1",
                TestDb.TEST_DB, seed.tenant().tenantId());

        assertTrue(verifier.unfreeze(seed.tenant(), freezeId, "operator-1").join());
        assertFalse(verifier.isFrozen(seed.tenant(), "operation", seed.operationId()).join());

        // Unfreeze is audited: lifted_by recorded.
        try (java.sql.Connection c = java.sql.DriverManager.getConnection(TestDb.conn(TestDb.TEST_DB));
             java.sql.PreparedStatement ps = c.prepareStatement(
                     "SELECT lifted_by, state FROM flow_freeze WHERE tenant_id=? AND freeze_id=?")) {
            ps.setObject(1, seed.tenant().tenantId());
            ps.setObject(2, freezeId);
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("operator-1", rs.getString(1));
                assertEquals("LIFTED", rs.getString(2));
            }
        }
    }
}
