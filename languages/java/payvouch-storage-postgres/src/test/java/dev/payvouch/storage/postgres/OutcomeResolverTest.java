package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.execution.Outcome;
import dev.payvouch.core.execution.OutcomeKind;
import dev.payvouch.core.money.Money;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.ProfileFact;
import dev.payvouch.core.providers.ProfileFactStatus;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.providers.ProviderProfileLoader;
import dev.payvouch.testing.FakeBehaviour;
import dev.payvouch.testing.FakeProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.5-S3-U/I/S: outcome resolver, unresolved queue and operator resolution. */
class OutcomeResolverTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static String profilesDir() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve("conformance");
            if (Files.isDirectory(candidate)) return candidate.resolve("provider-profiles").toString();
            dir = dir.getParent();
        }
        throw new IllegalStateException("conformance/ not found above " + Paths.get("").toAbsolutePath());
    }

    private static ProviderProfile paystackProfile() {
        return ProviderProfileLoader.loadFile(
                Paths.get(profilesDir(), "paystack", "profile.yaml").toString());
    }

    private static ProviderProfile conclusiveProfile() {
        return new ProviderProfile("fake", 1, false, false, Map.of(
                "not_found_conclusive", new ProfileFact("conclusive",
                        ProfileFactStatus.DOCUMENTED_AND_PROBED, List.of())));
    }

    private record Seed(UUID tenantId, UUID operationId) { }

    private static Seed seedAndExecuteUnknown(FakeProvider fake, String reference) throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 10000, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenantId, intentId);
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'CREATED')",
                TestDb.TEST_DB, tenantId, operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);

        ExecutionEngine engine = new ExecutionEngine(new OperationStore(TestDb.conn(TestDb.TEST_DB)));
        InitiateRequest request = new InitiateRequest(reference, Money.of(10000, "NGN"),
                "payer", "payee", "order-1", List.of("card"), null);
        Outcome outcome = engine.execute(TenantContext.create(tenantId), operationId, fake, request).join();
        assertEquals(OutcomeKind.UNKNOWN, outcome.kind());
        return new Seed(tenantId, operationId);
    }

    private static OutcomeResolver resolver() {
        return new OutcomeResolver(new OperationStore(TestDb.conn(TestDb.TEST_DB)),
                TestDb.conn(TestDb.TEST_DB));
    }

    @Test
    void resolverScheduleBackoff() {
        assertEquals(Duration.ofMinutes(1), ResolverSchedule.nextDelay(0));
        assertEquals(Duration.ofMinutes(5), ResolverSchedule.nextDelay(1));
        assertEquals(Duration.ofHours(24), ResolverSchedule.nextDelay(5));
        assertEquals(Duration.ofHours(24), ResolverSchedule.nextDelay(100));
    }

    @Test
    void c003LostResponseResolvesToSuccessWithOneCharge() throws Exception {
        FakeProvider fake = new FakeProvider();
        fake.script("req-c3", FakeBehaviour.AcceptThenLoseResponse);
        Seed seed = seedAndExecuteUnknown(fake, "req-c3");

        String finalState = resolver().resolve(TenantContext.create(seed.tenantId()), seed.operationId(),
                fake, paystackProfile()).join();
        assertEquals("SUCCEEDED", finalState);
        assertEquals(1, fake.callCount()); // only the initiate call; queries are not provider calls
    }

    @Test
    void c004InconclusiveNotFoundStaysUnknown() throws Exception {
        FakeProvider fake = new FakeProvider();
        fake.script("req-c4", FakeBehaviour.LoseResponse, FakeBehaviour.NotFound);
        Seed seed = seedAndExecuteUnknown(fake, "req-c4");

        String finalState = resolver().resolve(TenantContext.create(seed.tenantId()), seed.operationId(),
                fake, paystackProfile()).join();
        assertEquals("UNKNOWN", finalState);
        assertEquals(1, fake.callCount());
    }

    @Test
    void c005ConclusiveNotFoundRecordsNotExecutedWithoutRetry() throws Exception {
        FakeProvider fake = new FakeProvider();
        fake.script("req-c5", FakeBehaviour.LoseResponse, FakeBehaviour.NotFound);
        Seed seed = seedAndExecuteUnknown(fake, "req-c5");

        String finalState = resolver().resolve(TenantContext.create(seed.tenantId()), seed.operationId(),
                fake, conclusiveProfile()).join();
        assertEquals("NOT_EXECUTED", finalState);
        assertEquals(1, fake.callCount());
    }

    @Test
    void unresolvedQueueHasAgeValueAndOwner() throws Exception {
        FakeProvider fake = new FakeProvider();
        fake.script("req-q", FakeBehaviour.LoseResponse, FakeBehaviour.NotFound);
        Seed seed = seedAndExecuteUnknown(fake, "req-q");

        List<UnresolvedOperation> unresolved = resolver().unresolvedAllTenants().join();
        UnresolvedOperation item = unresolved.stream()
                .filter(u -> u.operationId().equals(seed.operationId())).findFirst().orElseThrow();
        assertEquals(seed.tenantId(), item.tenantId());
        assertEquals(10000, item.amountMinor());
        assertEquals("NGN", item.currency());
        assertTrue(!item.age().isNegative());
    }

    @Test
    void conflictingEvidenceOpensACase() throws Exception {
        FakeProvider fake = new FakeProvider();
        fake.script("req-x", FakeBehaviour.LoseResponse, FakeBehaviour.Reject);
        Seed seed = seedAndExecuteUnknown(fake, "req-x");

        // Prior evidence says accepted; new query says rejected -> conflict.
        TestDb.exec(
                "INSERT INTO operation_event(tenant_id,operation_id,seq,event_type,schema_version,occurred_at,redacted_payload) "
                        + "VALUES (?, ?, 99, 'resolution_query', 1, now(), '{\"status\":\"accepted\"}'::jsonb)",
                TestDb.TEST_DB, seed.tenantId(), seed.operationId());

        String finalState = resolver().resolve(TenantContext.create(seed.tenantId()), seed.operationId(),
                fake, paystackProfile()).join();
        assertEquals("QUARANTINED", finalState);
    }

    @Test
    void manualResolutionIsAuditedAndRequiresReason() throws Exception {
        FakeProvider fake = new FakeProvider();
        fake.script("req-m", FakeBehaviour.LoseResponse, FakeBehaviour.NotFound);
        Seed seed = seedAndExecuteUnknown(fake, "req-m");
        OutcomeResolver resolver = resolver();
        TenantContext tenant = TenantContext.create(seed.tenantId());

        assertThrows(CompletionException.class,
                () -> resolver.resolveManually(tenant, seed.operationId(), "op-1", "", "SUCCEEDED").join());
        assertThrows(CompletionException.class,
                () -> resolver.resolveManually(tenant, seed.operationId(), "", "reason", "SUCCEEDED").join());

        String finalState = resolver.resolveManually(tenant, seed.operationId(), "op-1",
                "verified with provider dashboard", "SUCCEEDED").join();
        assertEquals("SUCCEEDED", finalState);

        long count = TestDb.queryLong(
                "SELECT COUNT(*) FROM operation_event WHERE tenant_id=? AND operation_id=? AND event_type='manual_resolution'",
                TestDb.TEST_DB, seed.tenantId(), seed.operationId());
        assertEquals(1, count);
    }
}
