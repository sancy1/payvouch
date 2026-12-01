package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.payvouch.core.ExecutionState;
import dev.payvouch.core.operations.Attempt;
import dev.payvouch.core.operations.Operation;
import dev.payvouch.core.operations.PublicRef;
import dev.payvouch.core.storage.TenantContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P1.3-S3-U/I/S: payment operation identity. */
class OperationIdentityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static String vectorsDir() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve("conformance");
            if (Files.isDirectory(candidate)) return candidate.resolve("vectors").toString();
            dir = dir.getParent();
        }
        throw new IllegalStateException("conformance/ not found above " + Paths.get("").toAbsolutePath());
    }

    @Test
    void publicRefFormatVectors() throws Exception {
        JsonNode doc = MAPPER.readTree(Files.readString(
                Paths.get(vectorsDir(), "identity.json")));
        for (JsonNode v : doc.get("valid")) {
            String s = v.asText();
            assertEquals(s, PublicRef.parse(s).value());
        }
        for (JsonNode v : doc.get("invalid")) {
            String s = v.get("ref").asText();
            assertThrows(IllegalArgumentException.class, () -> PublicRef.parse(s));
        }
    }

    @Test
    void publicRefGenerationIsUniqueAndProviderSafe() {
        List<String> refs = new ArrayList<>();
        for (int i = 0; i < 1000; i++) refs.add(PublicRef.newRef().value());
        assertEquals(refs.size(), refs.stream().distinct().count());
        Pattern pattern = Pattern.compile("^pv-[0-9a-f]{32}$");
        for (String r : refs) assertTrue(pattern.matcher(r).matches());
    }

    private record Seed(UUID tenantId, UUID intentId) { }

    private static Seed seedTenantAndIntent() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 100, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenantId, intentId);
        return new Seed(tenantId, intentId);
    }

    private static OperationStore store() {
        return new OperationStore(TestDb.conn(TestDb.TEST_DB));
    }

    @Test
    void duplicatePublicRefRejectedUnderConcurrency() throws Exception {
        Seed seed = seedTenantAndIntent();
        OperationStore store = store();
        PublicRef sharedRef = PublicRef.newRef();
        store.saveOperation(new Operation(UUID.randomUUID(), sharedRef, seed.tenantId(),
                seed.intentId(), 1, ExecutionState.CREATED)).join();

        List<CompletableFuture<Boolean>> tasks = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            tasks.add(CompletableFuture.supplyAsync(() -> {
                try {
                    store.saveOperation(new Operation(UUID.randomUUID(), sharedRef, seed.tenantId(),
                            seed.intentId(), 1, ExecutionState.CREATED)).join();
                    return false;
                } catch (CompletionException e) {
                    return true;
                }
            }));
        }
        for (CompletableFuture<Boolean> t : tasks) assertTrue(t.join());
    }

    @Test
    void concurrentOperationsAllSucceedWithDistinctRefs() throws Exception {
        Seed seed = seedTenantAndIntent();
        OperationStore store = store();
        List<CompletableFuture<Operation>> tasks = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            tasks.add(CompletableFuture.supplyAsync(() -> {
                Operation op = new Operation(UUID.randomUUID(), PublicRef.newRef(), seed.tenantId(),
                        seed.intentId(), 1, ExecutionState.CREATED);
                store.saveOperation(op).join();
                return op;
            }));
        }
        List<Operation> ops = tasks.stream().map(CompletableFuture::join).toList();
        assertEquals(50, ops.stream().map(o -> o.publicRef().value()).distinct().count());
    }

    @Test
    void lookUpByProviderReferenceResolvesToOneOperation() throws Exception {
        Seed seed = seedTenantAndIntent();
        OperationStore store = store();
        Operation op = new Operation(UUID.randomUUID(), PublicRef.newRef(), seed.tenantId(),
                seed.intentId(), 1, ExecutionState.CREATED);
        store.saveOperation(op).join();
        store.saveAttempt(new Attempt(op.operationId(), seed.tenantId(), 1, "fake",
                "req-abc-123", "prov-ref-1", "PREPARED", 1)).join();

        TenantContext tenant = TenantContext.create(seed.tenantId());
        Operation byPublic = store.resolveByPublicRef(tenant, op.publicRef().value()).join();
        Operation byProvider = store.resolveByProviderRequestRef(tenant, "fake", "req-abc-123").join();
        assertNotNull(byPublic);
        assertNotNull(byProvider);
        assertEquals(op.operationId(), byPublic.operationId());
        assertEquals(op.operationId(), byProvider.operationId());
        assertEquals(op.publicRef().value(), byProvider.publicRef().value());

        // Cross-tenant resolution returns nothing.
        TenantContext otherTenant = TenantContext.create(UUID.randomUUID());
        assertNull(store.resolveByPublicRef(otherTenant, op.publicRef().value()).join());
        assertNull(store.resolveByProviderRequestRef(otherTenant, "fake", "req-abc-123").join());
    }
}
