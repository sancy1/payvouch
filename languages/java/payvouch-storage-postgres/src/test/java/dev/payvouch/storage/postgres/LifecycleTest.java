package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.ExecutionState;
import dev.payvouch.core.lifecycle.LifecycleDimension;
import dev.payvouch.core.lifecycle.LifecycleTables;
import dev.payvouch.core.lifecycle.TransitionRule;
import dev.payvouch.core.operations.ExecutionStateCodec;
import dev.payvouch.core.storage.TenantContext;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.4-S1-U/I/S: lifecycle state machine. */
class LifecycleTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    @Test
    void everyStateEventPairIsTested() {
        for (LifecycleDimension dim : LifecycleDimension.values()) {
            var rules = LifecycleTables.allRules(dim);
            var states = LifecycleTables.knownStates(dim);
            List<String> events = rules.stream().map(r -> r.event()).distinct().toList();
            for (String state : states) {
                for (String evt : events) {
                    var rule = rules.stream()
                            .filter(r -> r.from().equals(state) && r.event().equals(evt))
                            .findFirst().orElse(null);
                    if (rule == null)
                        assertNull(LifecycleTables.tryTransition(dim, state, evt));
                    else
                        assertEquals(rule.to(), LifecycleTables.tryTransition(dim, state, evt));
                }
            }
        }
    }

    @Test
    void illegalTransitionsAreRejected() {
        assertThrows(IllegalStateException.class, () -> LifecycleTables.requireTransition(
                LifecycleDimension.Execution, "CREATED", "confirmed_success"));
        assertThrows(IllegalStateException.class, () -> LifecycleTables.requireTransition(
                LifecycleDimension.Execution, "SUCCEEDED", "dispatch"));
        assertThrows(IllegalStateException.class, () -> LifecycleTables.requireTransition(
                LifecycleDimension.Amount, "FULL", "capture_full"));
        assertNull(LifecycleTables.tryTransition(LifecycleDimension.Dispute, "WON", "dispute_opened"));
    }

    @Test
    void randomLegalWalksNeverLeaveKnownStates() {
        Random random = new Random(7);
        for (LifecycleDimension dim : LifecycleDimension.values()) {
            var rules = LifecycleTables.allRules(dim);
            Map<String, List<TransitionRule>> byFrom = new HashMap<>();
            for (TransitionRule r : rules) byFrom.computeIfAbsent(r.from(), k -> new ArrayList<>()).add(r);
            String state = rules.get(0).from();
            for (int step = 0; step < 50; step++) {
                List<TransitionRule> options = byFrom.get(state);
                if (options == null || options.isEmpty()) break;
                TransitionRule rule = options.get(random.nextInt(options.size()));
                assertEquals(rule.to(), LifecycleTables.requireTransition(dim, state, rule.event()));
                state = rule.to();
                assertTrue(LifecycleTables.knownStates(dim).contains(state));
            }
        }
    }

    private static UUID[] seedOperation(ExecutionState initial) throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        TestDb.exec("INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 100, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenantId, intentId);
        TestDb.exec("INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, ?)",
                TestDb.TEST_DB, tenantId, operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId,
                ExecutionStateCodec.toStorageString(initial));
        return new UUID[]{tenantId, operationId};
    }

    @Test
    void happyPathWalkAndEventsWritten() throws Exception {
        UUID[] ids = seedOperation(ExecutionState.CREATED);
        UUID tenantId = ids[0], operationId = ids[1];
        OperationStore store = new OperationStore(TestDb.conn(TestDb.TEST_DB));
        TenantContext tenant = TenantContext.create(tenantId);

        String to1 = store.transition(tenant, operationId, 0, LifecycleDimension.Execution,
                "CREATED", "dispatch", null, null).join();
        assertEquals("IN_FLIGHT", to1);
        String to2 = store.transition(tenant, operationId, 1, LifecycleDimension.Execution,
                "IN_FLIGHT", "confirmed_success", null, null).join();
        assertEquals("SUCCEEDED", to2);

        long count = TestDb.queryLong(
                "SELECT COUNT(*) FROM operation_event WHERE tenant_id=? AND operation_id=?",
                TestDb.TEST_DB, tenantId, operationId);
        assertEquals(2L, count);
    }

    @Test
    void lostUpdateIsRejected() throws Exception {
        UUID[] ids = seedOperation(ExecutionState.CREATED);
        UUID tenantId = ids[0], operationId = ids[1];
        OperationStore store = new OperationStore(TestDb.conn(TestDb.TEST_DB));
        TenantContext tenant = TenantContext.create(tenantId);

        List<CompletableFuture<String>> futures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            futures.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return store.transition(tenant, operationId, 0, LifecycleDimension.Execution,
                            "CREATED", "dispatch", null, null).join();
                } catch (CompletionException e) {
                    if (e.getCause() instanceof ConcurrencyException) return "conflict";
                    throw e;
                }
            }));
        }
        List<String> results = futures.stream().map(CompletableFuture::join).toList();
        assertEquals(1, results.stream().filter(r -> r.equals("IN_FLIGHT")).count());
        assertEquals(1, results.stream().filter(r -> r.equals("conflict")).count());
    }

    @Test
    void lateMoneyAfterRejectionIsQuarantined() throws Exception {
        UUID[] ids = seedOperation(ExecutionState.CREATED);
        UUID tenantId = ids[0], operationId = ids[1];
        OperationStore store = new OperationStore(TestDb.conn(TestDb.TEST_DB));
        TenantContext tenant = TenantContext.create(tenantId);

        store.transition(tenant, operationId, 0, LifecycleDimension.Execution,
                "CREATED", "dispatch", null, null).join();
        store.transition(tenant, operationId, 1, LifecycleDimension.Execution,
                "IN_FLIGHT", "confirmed_rejection", null, null).join();
        String to = store.transition(tenant, operationId, 2, LifecycleDimension.Execution,
                "REJECTED", "late_success_evidence", null, null).join();
        assertEquals("QUARANTINED", to);
    }

    @Test
    void unmappedProviderStatusQuarantines() throws Exception {
        UUID[] ids = seedOperation(ExecutionState.CREATED);
        UUID tenantId = ids[0], operationId = ids[1];
        OperationStore store = new OperationStore(TestDb.conn(TestDb.TEST_DB));
        TenantContext tenant = TenantContext.create(tenantId);
        store.transition(tenant, operationId, 0, LifecycleDimension.Execution,
                "CREATED", "dispatch", null, null).join();
        store.quarantine(tenant, operationId, 1, "unmapped provider status: WEIRD_STATUS").join();

        String state = TestDb.queryString(
                "SELECT execution_state FROM operation WHERE tenant_id=? AND operation_id=?",
                TestDb.TEST_DB, tenantId, operationId);
        assertEquals("QUARANTINED", state);
    }

    @Test
    void amountSettlementDisputeDimensionsTransition() throws Exception {
        UUID[] ids = seedOperation(ExecutionState.CREATED);
        UUID tenantId = ids[0], operationId = ids[1];
        OperationStore store = new OperationStore(TestDb.conn(TestDb.TEST_DB));
        TenantContext tenant = TenantContext.create(tenantId);

        assertEquals("FULL", store.transition(tenant, operationId, 0, LifecycleDimension.Amount,
                "NONE", "capture_full", null, null).join());
        assertEquals("PARTIAL_REFUND", store.transition(tenant, operationId, 1, LifecycleDimension.Amount,
                "FULL", "refund_partial", null, null).join());
        assertEquals("PENDING", store.transition(tenant, operationId, 2, LifecycleDimension.Settlement,
                "NONE", "settlement_pending", null, null).join());
        assertEquals("OPEN", store.transition(tenant, operationId, 3, LifecycleDimension.Dispute,
                "NONE", "dispute_opened", null, null).join());
    }
}
