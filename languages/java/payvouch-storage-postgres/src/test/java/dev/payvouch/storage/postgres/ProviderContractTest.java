package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.money.Money;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderError;
import dev.payvouch.core.providers.ProviderErrorKind;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.providers.ProfileFactStatus;
import dev.payvouch.providers.ProviderProfileLoader;
import dev.payvouch.testing.FakeBehaviour;
import dev.payvouch.testing.FakeProvider;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;

/** T-P1.4-S2-U/I/S: provider adapter contract and capability model. */
class ProviderContractTest {

    private static String profilesDir() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve("conformance");
            if (Files.isDirectory(candidate)) return candidate.resolve("provider-profiles").toString();
            dir = dir.getParent();
        }
        throw new IllegalStateException("conformance/ not found above " + Paths.get("").toAbsolutePath());
    }

    private static InitiateRequest request(String reference) {
        return new InitiateRequest(reference, Money.of(10000, "NGN"),
                "payer_1", "payee_1", "order-1", List.of("card"), null);
    }

    @Test
    void fakePassesTheContractSuite() {
        FakeProvider fake = new FakeProvider();
        assertTrue(fake.capabilities().initiate());
        assertTrue(fake.capabilities().statusQuery());
        assertTrue(fake.capabilities().webhookVerification());

        var initiated = fake.initiate(request("req-1")).join();
        assertTrue(initiated.accepted());
        assertNotNull(initiated.providerRef());

        var status = fake.queryStatus("req-1").join();
        assertEquals("accepted", status.status());

        var webhook = fake.verifyWebhook("{}".getBytes(StandardCharsets.UTF_8),
                Map.of("x-fake-signature", "valid")).join();
        assertTrue(webhook.verified());
    }

    @Test
    void unsupportedOperationsFailBeforeAnyNetworkCall() {
        FakeProvider fake = new FakeProvider();
        ProviderAdapter adapter = fake; // default interface methods require the interface type
        int before = fake.callCount();
        assertThrows(CompletionException.class,
                () -> adapter.capture("ref", Money.of(1, "NGN")).join());
        assertThrows(CompletionException.class,
                () -> adapter.refund("ref", Money.of(1, "NGN")).join());
        assertThrows(CompletionException.class,
                () -> adapter.authorize(request("req-1")).join());
        assertThrows(CompletionException.class,
                () -> adapter.void_("ref").join());
        assertEquals(before, fake.callCount());
        assertFalse(fake.capabilities().capture());
        assertFalse(fake.capabilities().refund());
    }

    @Test
    void lostResponseIsUnknownNeverFailure() {
        FakeProvider fake = new FakeProvider();
        fake.script("req-lost", FakeBehaviour.AcceptThenLoseResponse);
        var result = fake.initiate(request("req-lost")).join();
        assertFalse(result.accepted());
        assertEquals(ProviderErrorKind.TIMEOUT, result.error().kind());
    }

    @Test
    void capabilityListingSmoke() {
        FakeProvider fake = new FakeProvider();
        var caps = fake.capabilities();
        assertTrue(caps.initiate() && caps.statusQuery() && caps.webhookVerification());
        assertFalse(caps.capture() || caps.refund() || caps.authorize() || caps.void_());
    }

    @Test
    void paystackProfileLoadsWithHonestFlags() {
        ProviderProfile profile = ProviderProfileLoader.loadFile(
                Paths.get(profilesDir(), "paystack", "profile.yaml").toString());
        assertEquals("paystack", profile.provider());
        assertFalse(profile.safeForRetry());
        assertFalse(profile.safeForFailover());
        assertEquals(ProfileFactStatus.DOCUMENTED, profile.facts().get("initiate_idempotency").status());
        assertEquals(ProfileFactStatus.PROBED, profile.facts().get("not_found_conclusive").status());
    }

    @Test
    void errorTaxonomyMapping() {
        assertEquals(ProviderErrorKind.AUTHENTICATION,
                ProviderError.fromProviderCode("auth_failed", "x").kind());
        assertEquals(ProviderErrorKind.RATE_LIMITED,
                ProviderError.fromProviderCode("rate_limit_exceeded", "x").kind());
        assertEquals(ProviderErrorKind.NOT_FOUND,
                ProviderError.fromProviderCode("reference_not_found", "x").kind());
        assertEquals(ProviderErrorKind.REJECTED,
                ProviderError.fromProviderCode("card_declined", "x").kind());
        assertEquals(ProviderErrorKind.UNKNOWN,
                ProviderError.fromProviderCode("something_else", "x").kind());
        assertEquals(ProviderErrorKind.UNKNOWN,
                ProviderError.fromProviderCode(null, "x").kind());
    }
}
