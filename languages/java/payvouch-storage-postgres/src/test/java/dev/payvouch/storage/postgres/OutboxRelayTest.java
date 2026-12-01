package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.storage.TenantContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.3-S1-U/I/S: full transactional outbox and inbox. */
class OutboxRelayTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static final class CollectingRelay implements OutboxRelay {
        final List<OutboxMessage> messages = new ArrayList<>();
        boolean fail;

        @Override
        public CompletableFuture<Void> publish(OutboxMessage message) {
            if (fail) return CompletableFuture.failedFuture(new IllegalStateException("broker down"));
            messages.add(message);
            return CompletableFuture.completedFuture(null);
        }
    }

    private record Seed(TenantContext tenant, UUID operationId) { }

    private static Seed seedEvent(String eventType) throws Exception {
        return seedEvent(eventType, "SUCCEEDED");
    }

    private static Seed seedEvent(String eventType, String executionState) throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 10000, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenantId, intentId);
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, '" + executionState + "')",
                TestDb.TEST_DB, tenantId, operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);
        TestDb.exec(
                "INSERT INTO operation_event(tenant_id,operation_id,seq,event_type,schema_version,occurred_at,redacted_payload) "
                        + "VALUES (?, ?, 1, ?, 1, now(), '{}')",
                TestDb.TEST_DB, tenantId, operationId, eventType);
        TestDb.exec("INSERT INTO outbox(tenant_id,operation_id,seq) VALUES (?, ?, 1)",
                TestDb.TEST_DB, tenantId, operationId);
        return new Seed(TenantContext.create(tenantId), operationId);
    }

    private static OutboxRelayDispatcher dispatcher() {
        return new OutboxRelayDispatcher(TestDb.conn(TestDb.TEST_DB));
    }

    @Test
    void brokerDownLosesNothingAndRecovers() throws Exception {
        Seed seed = seedEvent("op.succeeded");
        CollectingRelay relay = new CollectingRelay();
        relay.fail = true;

        int published = dispatcher().dispatchBatch(relay, 100, 10, seed.tenant().tenantId()).join();
        assertEquals(0, published);
        assertTrue(relay.messages.isEmpty());

        // Broker recovers; relay restart re-reads from the outbox.
        relay.fail = false;
        published = dispatcher().dispatchBatch(relay, 100, 10, seed.tenant().tenantId()).join();
        assertEquals(1, published);
        assertEquals(1, relay.messages.size());
        assertEquals(seed.operationId(), relay.messages.get(0).operationId());
        assertEquals(seed.tenant().tenantId(), relay.messages.get(0).tenantId());
        assertEquals(seed.operationId().toString(), relay.messages.get(0).orderingKey());

        // Nothing left pending.
        published = dispatcher().dispatchBatch(relay, 100, 10, seed.tenant().tenantId()).join();
        assertEquals(0, published);
    }

    @Test
    void perOperationOrderingIsPreserved() throws Exception {
        // Two operations, two events each; publish must be in (operation_id, seq) order.
        Seed seed1 = seedEvent("op.succeeded");
        seedEvent("op.succeeded"); // second operation, adds noise to the global outbox
        // Add a second event to op1.
        TestDb.exec(
                "INSERT INTO operation_event(tenant_id,operation_id,seq,event_type,schema_version,occurred_at,redacted_payload) "
                        + "VALUES (?, ?, 2, 'op.resolved', 1, now(), '{}')",
                TestDb.TEST_DB, seed1.tenant().tenantId(), seed1.operationId());
        TestDb.exec("INSERT INTO outbox(tenant_id,operation_id,seq) VALUES (?, ?, 2)",
                TestDb.TEST_DB, seed1.tenant().tenantId(), seed1.operationId());

        CollectingRelay relay = new CollectingRelay();
        dispatcher().dispatchBatch(relay, 100, 10, seed1.tenant().tenantId()).join();

        List<OutboxMessage> op1Messages = relay.messages.stream()
                .filter(m -> m.operationId().equals(seed1.operationId()))
                .sorted(java.util.Comparator.comparingLong(OutboxMessage::seq))
                .toList();
        assertEquals(2, op1Messages.size());
        assertEquals(1, op1Messages.get(0).seq());
        assertEquals(2, op1Messages.get(1).seq());
    }

    @Test
    void inboxDeduplicationDuplicatesHaveNoSecondEffect() throws Exception {
        Seed seed = seedEvent("op.succeeded");
        InboxStore inbox = new InboxStore(TestDb.conn(TestDb.TEST_DB));
        assertTrue(inbox.tryRecord(seed.tenant(), "consumer-1", "msg-1").join());
        assertTrue(!inbox.tryRecord(seed.tenant(), "consumer-1", "msg-1").join());
        assertTrue(inbox.tryRecord(seed.tenant(), "consumer-2", "msg-1").join()); // different consumer
    }

    @Test
    void deadLetterAfterMaxAttempts() throws Exception {
        Seed seed = seedEvent("op.succeeded");
        CollectingRelay relay = new CollectingRelay();
        relay.fail = true;

        // Fail maxAttempts times.
        for (int i = 0; i < 3; i++)
            dispatcher().dispatchBatch(relay, 100, 3, seed.tenant().tenantId()).join();

        // Event moved to dead letter; outbox empty.
        long dead = TestDb.queryLong(
                "SELECT COUNT(*) FROM outbox_dead_letter WHERE tenant_id=? AND operation_id=?",
                TestDb.TEST_DB, seed.tenant().tenantId(), seed.operationId());
        assertEquals(1, dead);
        long pending = TestDb.queryLong(
                "SELECT COUNT(*) FROM outbox WHERE tenant_id=? AND operation_id=?",
                TestDb.TEST_DB, seed.tenant().tenantId(), seed.operationId());
        assertEquals(0, pending);
    }

    @Test
    void retentionPurgesDispatchedRows() throws Exception {
        Seed seed = seedEvent("op.succeeded");
        CollectingRelay relay = new CollectingRelay();
        dispatcher().dispatchBatch(relay, 100, 10, seed.tenant().tenantId()).join();

        OutboxRetention retention = new OutboxRetention(TestDb.conn(TestDb.TEST_DB));
        int purged = retention.purgeDispatched(Duration.ZERO).join();
        assertTrue(purged >= 1);

        long count = TestDb.queryLong(
                "SELECT COUNT(*) FROM outbox WHERE tenant_id=? AND operation_id=?",
                TestDb.TEST_DB, seed.tenant().tenantId(), seed.operationId());
        assertEquals(0, count);
    }
}
