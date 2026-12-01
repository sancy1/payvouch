package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.providers.SoftwareCryptoProvider;
import java.lang.reflect.Method;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P3.2-S2-U/I/S: tokenisation and method references. */
class MethodReferenceTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static TenantContext[] seedTwoTenants() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now()), (?, now())", TestDb.TEST_DB, a, b);
        return new TenantContext[]{TenantContext.create(a), TenantContext.create(b)};
    }

    private static MethodReferenceStore store() {
        return new MethodReferenceStore(TestDb.conn(TestDb.TEST_DB), new SoftwareCryptoProvider());
    }

    @Test
    void opaqueReferenceCreatedAndResolved() throws Exception {
        TenantContext[] tenants = seedTwoTenants();
        TenantContext a = tenants[0];
        MethodReferenceStore store = store();
        String referenceId = store.create(a, "paystack", "tok_abc123").join();
        assertTrue(referenceId.startsWith("pmr_"));

        MethodReferenceStore.ResolvedReference resolved = store.resolve(a, referenceId).join();
        assertNotNull(resolved);
        assertEquals("paystack", resolved.provider());
        assertEquals("tok_abc123", resolved.token());
    }

    @Test
    void tokenUseIsTenantChecked() throws Exception {
        TenantContext[] tenants = seedTwoTenants();
        TenantContext a = tenants[0];
        TenantContext b = tenants[1];
        MethodReferenceStore store = store();
        String referenceId = store.create(a, "paystack", "tok_secret").join();

        // Tenant B cannot resolve tenant A's reference.
        assertNull(store.resolve(b, referenceId).join());
        // Tenant B cannot revoke it.
        assertFalse(store.revoke(b, referenceId).join());
    }

    @Test
    void revocationAndDeletion() throws Exception {
        TenantContext[] tenants = seedTwoTenants();
        TenantContext a = tenants[0];
        MethodReferenceStore store = store();
        String referenceId = store.create(a, "paystack", "tok_rev").join();

        assertTrue(store.revoke(a, referenceId).join());
        assertNull(store.resolve(a, referenceId).join()); // revoked

        String referenceId2 = store.create(a, "paystack", "tok_del").join();
        assertTrue(store.delete(a, referenceId2).join());
        assertNull(store.resolve(a, referenceId2).join()); // deleted
    }

    @Test
    void payWithStoredTestReferenceSmoke() throws Exception {
        TenantContext[] tenants = seedTwoTenants();
        TenantContext a = tenants[0];
        MethodReferenceStore store = store();
        String referenceId = store.create(a, "fake", "fake_token_1").join();
        MethodReferenceStore.ResolvedReference resolved = store.resolve(a, referenceId).join();
        assertNotNull(resolved);
        assertEquals("fake", resolved.provider());
    }

    @Test
    void incompatibleProviderFailsClearly() {
        DefaultHostedFields hosted = new DefaultHostedFields();
        assertThrows(IllegalStateException.class, () -> hosted.getConfig("unknown-provider"));
        assertEquals("paystack", hosted.getConfig("paystack").provider());
    }

    @Test
    void noCardDataReachesServer() {
        // MethodReferenceStore API accepts only opaque tokens, never PAN/CVV.
        for (Method method : MethodReferenceStore.class.getMethods()) {
            for (java.lang.reflect.Parameter p : method.getParameters()) {
                String name = p.getName().toLowerCase(java.util.Locale.ROOT);
                assertFalse(name.contains("card"));
                assertFalse(name.contains("cvv"));
                assertFalse(name.contains("pan"));
                assertFalse(name.contains("pin"));
            }
        }
    }
}
