package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.lifecycle.LifecycleDimension;
import dev.payvouch.core.lifecycle.LifecycleTables;
import dev.payvouch.core.money.Money;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.testing.FakeWebhookVerifier;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.7-S1-U: mutation and fuzz tests on money, state and webhook. */
class MutationFuzzTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    @Test
    void moneyFuzzAllocatePartsAlwaysSumToWhole() {
        Random random = new Random(42);
        for (int i = 0; i < 1000; i++) {
            long total = 1 + Math.floorMod(random.nextLong(), 1_000_000_000L);
            int weightCount = 1 + random.nextInt(5);
            List<Long> weights = new ArrayList<>();
            for (int w = 0; w < weightCount; w++) weights.add((long) (1 + random.nextInt(99)));
            List<Money> parts = Money.allocate(Money.of(total, "NGN"), weights);
            long sum = parts.stream().mapToLong(Money::minorUnits).sum();
            assertEquals(total, sum);
            for (Money p : parts) assertTrue(p.minorUnits() >= 0);
        }
    }

    @Test
    void stateTableFuzzEveryRuleIsLegalAndRandomPairsAreIllegal() {
        Random random = new Random(7);
        for (LifecycleDimension dim : LifecycleDimension.values()) {
            var rules = LifecycleTables.allRules(dim);
            assertTrue(!rules.isEmpty());
            for (var rule : rules)
                assertEquals(rule.to(), LifecycleTables.tryTransition(dim, rule.from(), rule.event()));

            List<String> states = new ArrayList<>(LifecycleTables.knownStates(dim));
            List<String> events = rules.stream().map(r -> r.event()).distinct().toList();
            for (int i = 0; i < 500; i++) {
                String from = states.get(random.nextInt(states.size()));
                String ev = events.get(random.nextInt(events.size()));
                boolean legal = rules.stream().anyMatch(r -> r.from().equals(from) && r.event().equals(ev));
                String result = LifecycleTables.tryTransition(dim, from, ev);
                assertEquals(legal, result != null);
            }
        }
    }

    @Test
    void webhookFuzzRandomBytesNeverChangeState() throws Exception {
        Random random = new Random(99);
        FakeWebhookVerifier verifier = new FakeWebhookVerifier("test-webhook-secret");
        WebhookInbox inbox = new WebhookInbox(TestDb.conn(TestDb.TEST_DB),
                new OperationStore(TestDb.conn(TestDb.TEST_DB)));
        UUID tenantId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now()) ON CONFLICT DO NOTHING",
                TestDb.TEST_DB, tenantId);
        TenantContext tenant = TenantContext.create(tenantId);

        for (int i = 0; i < 200; i++) {
            int length = random.nextInt(512);
            byte[] bytes = new byte[length];
            random.nextBytes(bytes);
            Map<String, String> headers = Map.of(
                    FakeWebhookVerifier.SIGNATURE_HEADER,
                    HexFormat.of().formatHex(bytes).toLowerCase(java.util.Locale.ROOT));
            WebhookReceipt receipt = inbox.receive(tenant, "fake", bytes, headers, verifier).join();
            assertEquals(WebhookReceiptKind.Rejected, receipt.kind());
        }
    }
}
