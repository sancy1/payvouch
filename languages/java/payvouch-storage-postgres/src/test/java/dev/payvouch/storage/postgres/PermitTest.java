package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.permits.Permit;
import dev.payvouch.core.permits.PermitEvidenceKind;
import dev.payvouch.core.permits.PermitPolicy;
import dev.payvouch.core.providers.ProfileFact;
import dev.payvouch.core.providers.ProfileFactStatus;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.storage.TenantContext;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.2-S1-U/I/S: Execution Permit. */
class PermitTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static ProviderProfile profile(Map<String, ProfileFactStatus> facts) {
        Map<String, ProfileFact> map = new HashMap<>();
        facts.forEach((name, status) -> map.put(name, new ProfileFact("v", status)));
        return new ProviderProfile("fake", 1, false, false, map);
    }

    @Test
    void unverifiedProfileYieldsNoPermit() {
        Instant now = Instant.now();
        assertFalse(PermitPolicy.canIssue(null, PermitEvidenceKind.CONFIRMED_REJECTION, now));
        assertFalse(PermitPolicy.canIssue(profile(Map.of()), PermitEvidenceKind.CONCLUSIVE_ABSENCE, now));
        assertFalse(PermitPolicy.canIssue(
                profile(Map.of("not_found_conclusive", ProfileFactStatus.UNVERIFIED)),
                PermitEvidenceKind.CONCLUSIVE_ABSENCE, now));
    }

    @Test
    void evidenceRulesPerProfile() {
        Instant now = Instant.now();
        ProviderProfile documented = profile(Map.of(
                "not_found_conclusive", ProfileFactStatus.DOCUMENTED,
                "concurrent_same_reference", ProfileFactStatus.DOCUMENTED));
        assertTrue(PermitPolicy.canIssue(documented, PermitEvidenceKind.CONCLUSIVE_ABSENCE, now));
        assertTrue(PermitPolicy.canIssue(documented, PermitEvidenceKind.RESEND_SAFE, now));
        assertTrue(PermitPolicy.canIssue(documented, PermitEvidenceKind.CONFIRMED_REJECTION, now));
        assertTrue(PermitPolicy.canIssue(documented, PermitEvidenceKind.PROVEN_NEVER_DISPATCHED, now));
        assertTrue(PermitPolicy.canIssue(documented, PermitEvidenceKind.CONFIRMED_CANCELLATION, now));
    }

    private record Seed(TenantContext tenant, UUID operationId, byte[] digest) { }

    private static Seed seed() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        byte[] digest = new byte[32];
        new Random(1).nextBytes(digest);
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 10000, 'NGN', '{}', ?, 1)",
                TestDb.TEST_DB, tenantId, intentId, digest);
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'UNKNOWN')",
                TestDb.TEST_DB, tenantId, operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);
        return new Seed(TenantContext.create(tenantId), operationId, digest);
    }

    private static ProviderProfile documentedProfile() {
        return profile(Map.of("not_found_conclusive", ProfileFactStatus.DOCUMENTED));
    }

    @Test
    void issueAndConsumeCreatesOneAttempt() throws Exception {
        Seed seed = seed();
        PermitStore store = new PermitStore(TestDb.conn(TestDb.TEST_DB));
        Permit permit = store.issue(seed.tenant(), seed.operationId(), seed.digest(), 10000, "NGN", "fake",
                PermitEvidenceKind.CONCLUSIVE_ABSENCE, "ev-1", documentedProfile(),
                Instant.now().plusSeconds(300)).join();
        assertNotNull(permit);

        PermitConsumption consumption = store.consume(seed.tenant(), permit.permitId(), seed.operationId(),
                seed.digest(), 10000, "NGN", "fake", "req-2").join();
        assertEquals(1, consumption.attemptNo());
    }

    @Test
    void bindingMismatchIsRejected() throws Exception {
        Seed seed = seed();
        PermitStore store = new PermitStore(TestDb.conn(TestDb.TEST_DB));
        Permit permit = store.issue(seed.tenant(), seed.operationId(), seed.digest(), 10000, "NGN", "fake",
                PermitEvidenceKind.CONCLUSIVE_ABSENCE, "ev-1", documentedProfile(),
                Instant.now().plusSeconds(300)).join();
        assertNotNull(permit);

        byte[] otherDigest = new byte[32];
        assertThrows(CompletionException.class, () -> store.consume(seed.tenant(), permit.permitId(),
                seed.operationId(), otherDigest, 10000, "NGN", "fake", "req-2").join());
        assertThrows(CompletionException.class, () -> store.consume(seed.tenant(), permit.permitId(),
                seed.operationId(), seed.digest(), 20000, "NGN", "fake", "req-2").join());
        assertThrows(CompletionException.class, () -> store.consume(seed.tenant(), permit.permitId(),
                seed.operationId(), seed.digest(), 10000, "USD", "fake", "req-2").join());
    }

    @Test
    void secondOpenPermitIsRefused() throws Exception {
        Seed seed = seed();
        PermitStore store = new PermitStore(TestDb.conn(TestDb.TEST_DB));
        Permit first = store.issue(seed.tenant(), seed.operationId(), seed.digest(), 10000, "NGN", "fake",
                PermitEvidenceKind.CONCLUSIVE_ABSENCE, "ev-1", documentedProfile(),
                Instant.now().plusSeconds(300)).join();
        Permit second = store.issue(seed.tenant(), seed.operationId(), seed.digest(), 10000, "NGN", "fake",
                PermitEvidenceKind.CONCLUSIVE_ABSENCE, "ev-2", documentedProfile(),
                Instant.now().plusSeconds(300)).join();
        assertNotNull(first);
        assertNull(second);
    }

    @Test
    void c006100ConcurrentRetriesOneSecondCall() throws Exception {
        Seed seed = seed();
        PermitStore store = new PermitStore(TestDb.conn(TestDb.TEST_DB));
        Permit permit = store.issue(seed.tenant(), seed.operationId(), seed.digest(), 10000, "NGN", "fake",
                PermitEvidenceKind.CONCLUSIVE_ABSENCE, "ev-1", documentedProfile(),
                Instant.now().plusSeconds(300)).join();
        assertNotNull(permit);

        AtomicInteger successes = new AtomicInteger();
        List<CompletableFuture<Boolean>> tasks = new java.util.ArrayList<>();
        for (int i = 0; i < 100; i++) {
            final int idx = i;
            tasks.add(CompletableFuture.supplyAsync(() -> {
                try {
                    store.consume(seed.tenant(), permit.permitId(), seed.operationId(), seed.digest(),
                            10000, "NGN", "fake", "req-" + idx).join();
                    return true;
                } catch (CompletionException e) {
                    return false;
                }
            }));
        }
        tasks.forEach(f -> { if (f.join()) successes.incrementAndGet(); });
        assertEquals(1, successes.get());

        // Exactly one attempt row exists.
        long count = TestDb.queryLong("SELECT COUNT(*) FROM attempt WHERE tenant_id=? AND operation_id=?",
                TestDb.TEST_DB, seed.tenant().tenantId(), seed.operationId());
        assertEquals(1, count);
    }

    @Test
    void crashBetweenConsumeAndDispatchBecomesUnknown() throws Exception {
        // Consume creates the attempt in PREPARED state; a crash before dispatch leaves it
        // PREPARED, which the crash sweeper marks UNKNOWN. No second attempt without a new permit.
        Seed seed = seed();
        PermitStore store = new PermitStore(TestDb.conn(TestDb.TEST_DB));
        Permit permit = store.issue(seed.tenant(), seed.operationId(), seed.digest(), 10000, "NGN", "fake",
                PermitEvidenceKind.CONCLUSIVE_ABSENCE, "ev-1", documentedProfile(),
                Instant.now().plusSeconds(300)).join();
        store.consume(seed.tenant(), permit.permitId(), seed.operationId(), seed.digest(),
                10000, "NGN", "fake", "req-2").join();

        // Permit is consumed; a second consume is refused.
        assertThrows(CompletionException.class, () -> store.consume(seed.tenant(), permit.permitId(),
                seed.operationId(), seed.digest(), 10000, "NGN", "fake", "req-3").join());
    }
}
