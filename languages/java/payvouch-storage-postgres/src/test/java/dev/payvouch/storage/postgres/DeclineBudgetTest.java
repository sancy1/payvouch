package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.declines.DeclineClass;
import dev.payvouch.core.declines.DeclineClassifier;
import dev.payvouch.core.storage.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.3-S3-U/I/S: decline classification and retry budgets. */
class DeclineBudgetTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    @Test
    void hardDeclinesNeverRetried() {
        for (String code : new String[]{"fraud", "invalid_account", "do_not_honor", "lost_card"}) {
            var d = DeclineClassifier.classify(code, null);
            assertEquals(DeclineClass.HARD, d.clazz());
            assertFalse(d.mayRetry());
        }
    }

    @Test
    void softAndUnknownAreRetryableButUnknownIsNotSoft() {
        var soft = DeclineClassifier.classify("insufficient_funds", null);
        assertEquals(DeclineClass.SOFT, soft.clazz());
        assertTrue(soft.mayRetry());

        var unknown = DeclineClassifier.classify("some_new_code", null);
        assertEquals(DeclineClass.UNKNOWN, unknown.clazz());
        assertNotEquals(DeclineClass.SOFT, unknown.clazz());
        assertTrue(unknown.mayRetry()); // treated as soft per errors.csv, audited as Unknown
    }

    @Test
    void authenticationRequiredNeedsCustomerAction() {
        var d = DeclineClassifier.classify("3ds_required", null);
        assertEquals(DeclineClass.AUTHENTICATION_REQUIRED, d.clazz());
        assertFalse(d.mayRetry());
    }

    private record Seed(TenantContext tenant, UUID operationId) { }

    private static Seed seed() throws Exception {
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
                        + "VALUES (?, ?, ?, ?, 1, 'REJECTED')",
                TestDb.TEST_DB, tenantId, operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);
        return new Seed(TenantContext.create(tenantId), operationId);
    }

    private static RetryBudgetStore store() {
        return new RetryBudgetStore(TestDb.conn(TestDb.TEST_DB));
    }

    @Test
    void budgetNeverExceededUnderConcurrency() throws Exception {
        Seed seed = seed();
        RetryBudgetStore store = store();
        List<CompletableFuture<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            tasks.add(CompletableFuture.supplyAsync(() ->
                    store.tryConsume(seed.tenant(), seed.operationId(), 3,
                            java.time.Duration.ofHours(24)).join()));
        }
        AtomicInteger consumed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        for (CompletableFuture<Boolean> t : tasks) {
            if (t.join()) consumed.incrementAndGet();
            else rejected.incrementAndGet();
        }
        assertEquals(3, consumed.get());
        assertEquals(97, rejected.get());
    }

    @Test
    void hardDeclineDecisionNeverConsumesBudget() throws Exception {
        Seed seed = seed();
        RetryBudgetStore store = store();
        RetryDecision decision = store.decide(seed.tenant(), seed.operationId(), "fraud", null).join();
        assertFalse(decision.mayRetry());
        assertEquals(DeclineClass.HARD, decision.classification().clazz());

        // Budget untouched: a soft decline can still consume.
        RetryDecision soft = store.decide(seed.tenant(), seed.operationId(), "insufficient_funds", null).join();
        assertTrue(soft.mayRetry());
    }

    @Test
    void oneScheduledRetrySmoke() throws Exception {
        Seed seed = seed();
        RetryBudgetStore store = store();
        RetryDecision first = store.decide(seed.tenant(), seed.operationId(), "insufficient_funds", null,
                2, java.time.Duration.ofHours(24)).join();
        assertTrue(first.mayRetry());
        RetryDecision second = store.decide(seed.tenant(), seed.operationId(), "insufficient_funds", null,
                2, java.time.Duration.ofHours(24)).join();
        assertTrue(second.mayRetry());
        RetryDecision third = store.decide(seed.tenant(), seed.operationId(), "insufficient_funds", null,
                2, java.time.Duration.ofHours(24)).join();
        assertFalse(third.mayRetry()); // budget exhausted
    }
}
