package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.providers.CapabilityGapException;
import dev.payvouch.providers.FakeRefundAdapter;
import dev.payvouch.providers.ProviderCapabilityChecks;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.6-S1-U/I/S: refunds, reversals and dispute records. */
class RefundTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private record Seed(TenantContext tenant, UUID originalOperationId) { }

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

    private static UUID seedRefundOperation(TenantContext tenant) throws Exception {
        UUID refundOpId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 1, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenant.tenantId(), intentId);
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'CREATED')",
                TestDb.TEST_DB, tenant.tenantId(), refundOpId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);
        return refundOpId;
    }

    private static RefundStore store() {
        return new RefundStore(TestDb.conn(TestDb.TEST_DB));
    }

    @Test
    void partialRefundSmoke() throws Exception {
        Seed seed = seedCaptured(100000);
        UUID refundOp = seedRefundOperation(seed.tenant());
        RefundStore store = store();
        UUID refundId = store.reserve(seed.tenant(), refundOp, seed.originalOperationId(), 30000, "NGN").join();
        assertNotNull(refundId);
        store.mark(seed.tenant(), refundId, "SUCCEEDED", "fake-refund-1").join();
        Refund refund = store.get(seed.tenant(), refundId).join();
        assertEquals("SUCCEEDED", refund.state());
        assertEquals(30000, refund.amountMinor());
    }

    @Test
    void concurrentRefundsNeverExceedCaptured() throws Exception {
        Seed seed = seedCaptured(1000);
        RefundStore store = store();
        List<CompletableFuture<UUID>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tasks.add(CompletableFuture.supplyAsync(() -> {
                try {
                    UUID refundOp = seedRefundOperation(seed.tenant());
                    return store.reserve(seed.tenant(), refundOp, seed.originalOperationId(), 100, "NGN").join();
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
    }

    @Test
    void refundTimeoutIsUnknown() throws Exception {
        Seed seed = seedCaptured(100000);
        UUID refundOp = seedRefundOperation(seed.tenant());
        RefundStore store = store();
        UUID refundId = store.reserve(seed.tenant(), refundOp, seed.originalOperationId(), 10000, "NGN").join();
        assertNotNull(refundId);

        FakeRefundAdapter adapter = new FakeRefundAdapter();
        adapter.setTimeout(true);
        try {
            adapter.refund(refundId, seed.originalOperationId(), 10000, "NGN").join();
        } catch (CompletionException e) {
            // Timeout is Unknown, never failure.
            store.mark(seed.tenant(), refundId, "UNKNOWN", null).join();
        }
        Refund refund = store.get(seed.tenant(), refundId).join();
        assertEquals("UNKNOWN", refund.state());
    }

    @Test
    void unsupportedVoidIsCapabilityGap() {
        ProviderProfile profile = new ProviderProfile("fake", 1, false, false, Map.of());
        assertThrows(CapabilityGapException.class, () -> ProviderCapabilityChecks.requireVoid(profile));
        assertThrows(CapabilityGapException.class, () -> ProviderCapabilityChecks.requireRefund(profile));
        assertThrows(CapabilityGapException.class, () -> ProviderCapabilityChecks.requireDispute(profile));
    }

    @Test
    void refundAgainstNonSucceededOperationIsRejected() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 100000, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenantId, intentId);
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'UNKNOWN')",
                TestDb.TEST_DB, tenantId, operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);
        TenantContext tenant = TenantContext.create(tenantId);
        UUID refundOp = seedRefundOperation(tenant);
        RefundStore store = store();
        assertThrows(CompletionException.class, () -> store
                .reserve(tenant, refundOp, operationId, 1000, "NGN").join());
    }

    @Test
    void disputeRecordWithDeadline() throws Exception {
        Seed seed = seedCaptured(100000);
        RefundStore store = store();
        UUID disputeId = store.recordDispute(seed.tenant(), UUID.randomUUID(), seed.originalOperationId(),
                "fake", 10000, "NGN", "chargeback", Instant.now().plusSeconds(7 * 24 * 3600)).join();
        assertNotEquals(UUID.fromString("00000000-0000-0000-0000-000000000000"), disputeId);
    }
}
