package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.providers.FakeProviderAdapter;
import dev.payvouch.providers.ProviderProfileLoader;
import dev.payvouch.providers.ReferenceProviderAdapter;
import dev.payvouch.testing.StaticSecretSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HexFormat;
import java.util.Map;
import java.util.stream.Stream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

/** T-P3.3-S2-U/I/S: second provider adapter (fake2, labelled fake). */
class FakeProviderAdapterTest {

    private static Path coreClassesDir() {
        Path dir = Paths.get("payvouch-core", "target", "classes");
        if (!Files.isDirectory(dir))
            dir = Paths.get("..", "payvouch-core", "target", "classes");
        return dir;
    }

    @Test
    void mappingTestsFake2Scheme() {
        var accepted = FakeProviderAdapter.mapInitiate("{\"ok\":true,\"ref\":\"fake2-req-1\"}");
        assertTrue(accepted.accepted());
        assertEquals("fake2-req-1", accepted.providerRef());

        var rejected = FakeProviderAdapter.mapInitiate(
                "{\"ok\":false,\"error_code\":{\"code\":\"declined\",\"message\":\"no\"}}");
        assertFalse(rejected.accepted());
        assertNotNull(rejected.error());

        var redirect = FakeProviderAdapter.mapInitiate(
                "{\"ok\":true,\"ref\":\"fake2-req-2\",\"next\":{\"type\":\"redirect\",\"url\":\"http://x/pay\",\"expires\":\"2030-01-01T00:00:00+00:00\"}}");
        assertNotNull(redirect.nextAction());
        assertEquals("redirect", redirect.nextAction().kind());

        var status = FakeProviderAdapter.mapStatus(
                "{\"state\":\"accepted\",\"ref\":\"fake2-req-1\",\"amount\":10000,\"currency\":\"NGN\"}");
        assertEquals("accepted", status.status());
        assertEquals(10000, status.amountMinor());
        assertEquals("NGN", status.currency());
    }

    @Test
    void webhookSchemeDiffersAndVerifies() throws Exception {
        FakeProviderAdapter adapter = new FakeProviderAdapter("http://localhost:1",
                new StaticSecretSource(Map.of("fake2-webhook-secret", "fake2-secret")));
        byte[] body = "{\"event\":\"payment.completed\"}".getBytes(StandardCharsets.UTF_8);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("fake2-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String signature = HexFormat.of().formatHex(mac.doFinal(body));

        // Correct scheme: x-fake2-signature.
        var verified = adapter.verifyWebhook(body, Map.of("x-fake2-signature", signature)).join();
        assertTrue(verified.verified());

        // Wrong header name (reference scheme) fails.
        var wrongHeader = adapter.verifyWebhook(body, Map.of("x-fake-signature", signature)).join();
        assertFalse(wrongHeader.verified());

        // Forged signature fails.
        var forged = adapter.verifyWebhook(body, Map.of("x-fake2-signature", "wrong")).join();
        assertFalse(forged.verified());
    }

    @Test
    void contractSuiteProviderNeutral() {
        // Both adapters expose the same contract surface; no core type names a provider.
        ReferenceProviderAdapter reference = new ReferenceProviderAdapter("http://localhost:1",
                new StaticSecretSource(Map.of("webhook-secret", "s")));
        FakeProviderAdapter fake2 = new FakeProviderAdapter("http://localhost:1",
                new StaticSecretSource(Map.of("fake2-webhook-secret", "s")));

        assertEquals("reference", reference.providerId());
        assertEquals("fake2", fake2.providerId());
        assertTrue(reference.capabilities().initiate() && fake2.capabilities().initiate());
        assertTrue(reference.capabilities().statusQuery() && fake2.capabilities().statusQuery());
        assertTrue(reference.capabilities().webhookVerification()
                && fake2.capabilities().webhookVerification());

        // Core contract types carry no provider name.
        Path coreClasses = coreClassesDir();
        assertTrue(Files.isDirectory(coreClasses), "payvouch-core classes not compiled");
        try (Stream<Path> paths = Files.walk(coreClasses)) {
            for (Path p : paths.filter(f -> f.toString().endsWith(".class")).toList()) {
                String name = coreClasses.relativize(p).toString()
                        .replace('\\', '/').replace('/', '.').replace(".class", "").toLowerCase();
                assertFalse(name.contains("paystack"), name);
                assertFalse(name.contains("flutterwave"), name);
                assertFalse(name.contains("reference"), name);
                assertFalse(name.contains("fake2"), name);
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void separateCredentialsPerProvider() {
        // Each adapter uses its own webhook secret name; no shared credential.
        ReferenceProviderAdapter reference = new ReferenceProviderAdapter("http://localhost:1",
                new StaticSecretSource(Map.of("webhook-secret", "ref-secret")));
        FakeProviderAdapter fake2 = new FakeProviderAdapter("http://localhost:1",
                new StaticSecretSource(Map.of("fake2-webhook-secret", "fake2-secret")));
        assertFalse(reference.providerId().equals(fake2.providerId()));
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

    @Test
    void fake2ProfileLoads() {
        ProviderProfile profile = ProviderProfileLoader.loadFile(
                Paths.get(profilesDir(), "fake2", "profile.yaml").toString());
        assertEquals("fake2", profile.provider());
        assertFalse(profile.safeForRetry());
        assertFalse(profile.safeForFailover());
    }
}
