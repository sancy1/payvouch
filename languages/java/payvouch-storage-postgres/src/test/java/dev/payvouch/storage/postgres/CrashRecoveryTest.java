package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.payvouch.core.lifecycle.LifecycleDimension;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.providers.ProviderProfileLoader;
import dev.payvouch.testing.FakeProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.5-S4-U/I/S: crash recovery. */
class CrashRecoveryTest {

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

    private record Seed(UUID tenantId, UUID operationId) { }

    private static Seed seedInFlight(String leaseInterval) throws Exception {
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
                        + "VALUES (?, ?, ?, ?, 1, 'IN_FLIGHT')",
                TestDb.TEST_DB, tenantId, operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);
        TestDb.exec(
                "INSERT INTO attempt(tenant_id,operation_id,attempt_no,provider_id,provider_request_ref,dispatch_state,fencing_token,lease_expires_at) "
                        + "VALUES (?, ?, 1, 'fake', 'req-crash', 'DISPATCHING', 1, now() + interval '" + leaseInterval + "')",
                TestDb.TEST_DB, tenantId, operationId);
        return new Seed(tenantId, operationId);
    }

    private static OperationStore store() {
        return new OperationStore(TestDb.conn(TestDb.TEST_DB));
    }

    private static String state(UUID tenantId, UUID operationId) throws Exception {
        return store().getOperationState(TenantContext.create(tenantId), operationId).join().executionState();
    }

    @Test
    void leaseExpiryRules() {
        assertEquals(60, CrashRecoverySweeper.leaseSeconds(Duration.ofSeconds(10)));
        assertEquals(130, CrashRecoverySweeper.leaseSeconds(Duration.ofSeconds(100)));
    }

    @Test
    void staleInFlightIsSweptToUnknown() throws Exception {
        Seed seed = seedInFlight("-1 minute");
        CrashRecoverySweeper sweeper = new CrashRecoverySweeper(store(), TestDb.conn(TestDb.TEST_DB));
        assertEquals(1, sweeper.sweep(seed.tenantId()).join());
        assertEquals(0, sweeper.sweep(seed.tenantId()).join()); // resumable: second sweep finds nothing
        assertEquals("UNKNOWN", state(seed.tenantId(), seed.operationId()));
    }

    @Test
    void freshLeaseIsNotSwept() throws Exception {
        Seed seed = seedInFlight("1 hour");
        CrashRecoverySweeper sweeper = new CrashRecoverySweeper(store(), TestDb.conn(TestDb.TEST_DB));
        assertEquals(0, sweeper.sweep(seed.tenantId()).join());
    }

    @Test
    void staleWorkerCannotWrite() throws Exception {
        Seed seed = seedInFlight("-1 minute");
        OperationStore store = store();
        TenantContext tenant = TenantContext.create(seed.tenantId());
        OperationStore.OperationState before = store.getOperationState(tenant, seed.operationId()).join();

        CrashRecoverySweeper sweeper = new CrashRecoverySweeper(store, TestDb.conn(TestDb.TEST_DB));
        sweeper.sweep(seed.tenantId()).join();

        long version = before.rowVersion();
        assertThrows(CompletionException.class, () -> store.transition(tenant, seed.operationId(), version,
                LifecycleDimension.Execution, "IN_FLIGHT", "confirmed_success", null, null).join());
    }

    @Test
    void killAfterDispatchShowsAtMostOneProviderCall() throws Exception {
        // Crash AFTER the provider call but BEFORE the outcome was recorded.
        Seed seed = seedInFlight("-1 minute");
        FakeProvider fake = new FakeProvider();
        // Simulate the provider call that happened before the crash:
        fake.callAsync("req-crash", "payload").join();
        assertEquals(1, fake.callCount());

        CrashRecoverySweeper sweeper = new CrashRecoverySweeper(store(), TestDb.conn(TestDb.TEST_DB));
        sweeper.sweepAllTenants().join();

        // Recovery resolves via status query; never re-dispatches.
        ProviderProfile profile = paystackProfile();
        OutcomeResolver resolver = new OutcomeResolver(store(), TestDb.conn(TestDb.TEST_DB));
        String finalState = resolver.resolve(TenantContext.create(seed.tenantId()), seed.operationId(),
                fake, profile).join();
        assertEquals("SUCCEEDED", finalState);
        assertEquals(1, fake.callCount()); // still exactly one provider call
    }

    @Test
    void killBeforeDispatchRecoversWithoutAnyProviderCall() throws Exception {
        // Crash AFTER attempt commit but BEFORE dispatch: provider never called.
        Seed seed = seedInFlight("-1 minute");
        FakeProvider fake = new FakeProvider();
        assertEquals(0, fake.callCount());

        CrashRecoverySweeper sweeper = new CrashRecoverySweeper(store(), TestDb.conn(TestDb.TEST_DB));
        sweeper.sweepAllTenants().join();

        ProviderProfile profile = paystackProfile();
        OutcomeResolver resolver = new OutcomeResolver(store(), TestDb.conn(TestDb.TEST_DB));
        String finalState = resolver.resolve(TenantContext.create(seed.tenantId()), seed.operationId(),
                fake, profile).join();
        assertEquals("SUCCEEDED", finalState);
        assertEquals(0, fake.callCount()); // recovery never re-dispatches
    }
}
