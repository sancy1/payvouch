package dev.payvouch.provider.paystack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.money.Money;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.InitiateResult;
import dev.payvouch.core.providers.ProviderErrorKind;
import dev.payvouch.core.providers.StatusResult;
import dev.payvouch.core.providers.WebhookVerification;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

/** Unit tests for the Paystack adapter using a stub HTTP client. No live calls. */
class PaystackAdapterTest {

    private static PaystackAdapter adapterWith(FakeHttpClient client, String payerEmail) {
        PaystackOptions options = new PaystackOptions("sk_test_fake", null,
                "https://api.paystack.co", "http://localhost/callback", payerEmail, null);
        return new PaystackAdapter(options, client);
    }

    private static PaystackAdapter adapterWith(FakeHttpClient client) {
        return adapterWith(client, "payer@example.com");
    }

    private static InitiateRequest req(String reference) {
        return new InitiateRequest(reference, Money.of(10000, "NGN"), "payer@example.com",
                "payee", "order-1", List.of("card"), null);
    }

    @Test
    void initiateReturnsAuthorizationUrl() {
        FakeHttpClient client = new FakeHttpClient();
        client.responseBody = "{\"status\":true,\"message\":\"Authorization URL created\",\"data\":{\"authorization_url\":\"https://checkout.paystack.com/abc\",\"access_code\":\"abc\",\"reference\":\"pv-test-001\"}}";
        InitiateResult result = adapterWith(client).initiate(req("pv-test-001")).join();
        assertTrue(result.accepted());
        assertEquals("pv-test-001", result.providerRef());
        assertNotNull(result.nextAction());
        assertEquals("redirect", result.nextAction().kind());
        assertTrue(result.nextAction().url().contains("checkout.paystack.com"));
    }

    @Test
    void initiateRejectsInvalidReference() {
        FakeHttpClient client = new FakeHttpClient();
        client.failWith = new RuntimeException("should not be called");
        InitiateResult result = adapterWith(client).initiate(req("bad ref!")).join();
        assertFalse(result.accepted());
        assertEquals(ProviderErrorKind.INVALID_REQUEST, result.error().kind());
        assertEquals(0, client.calls);
    }

    @Test
    void initiateMapsProviderError() {
        FakeHttpClient client = new FakeHttpClient();
        client.status = 400;
        client.responseBody = "{\"status\":false,\"message\":\"Invalid amount\"}";
        InitiateResult result = adapterWith(client).initiate(req("pv-test-001")).join();
        assertFalse(result.accepted());
        assertEquals(ProviderErrorKind.INVALID_REQUEST, result.error().kind());
    }

    @Test
    void queryStatusMapsSuccess() {
        FakeHttpClient client = new FakeHttpClient();
        client.responseBody = "{\"status\":true,\"data\":{\"status\":\"success\",\"amount\":10000,\"currency\":\"NGN\"}}";
        StatusResult result = adapterWith(client).queryStatus("pv-test-001").join();
        assertEquals("accepted", result.status());
        assertEquals(10000L, result.amountMinor());
        assertEquals("NGN", result.currency());
    }

    @Test
    void queryStatusMapsFailed() {
        FakeHttpClient client = new FakeHttpClient();
        client.responseBody = "{\"status\":true,\"data\":{\"status\":\"failed\",\"amount\":10000,\"currency\":\"NGN\"}}";
        StatusResult result = adapterWith(client).queryStatus("pv-test-001").join();
        assertEquals("rejected", result.status());
    }

    @Test
    void queryStatusMapsNotFound() {
        FakeHttpClient client = new FakeHttpClient();
        client.responseBody = "{\"status\":false,\"message\":\"Transaction reference not found\"}";
        StatusResult result = adapterWith(client).queryStatus("pv-missing").join();
        assertEquals("not_found", result.status());
    }

    @Test
    void queryStatusNotFoundHttp400WithCode() {
        // Real Paystack shape observed 2026-11-29: HTTP 400, code transaction_not_found.
        FakeHttpClient client = new FakeHttpClient();
        client.status = 400;
        client.responseBody = "{\"status\":false,\"message\":\"Transaction reference not found.\",\"code\":\"transaction_not_found\"}";
        StatusResult result = adapterWith(client).queryStatus("pv-missing").join();
        assertEquals("not_found", result.status());
        assertEquals("transaction_not_found", result.error().providerCode());
    }

    @Test
    void queryStatusAbandonedIsUnknown() {
        // Sandbox-verified: unpaid initialized transaction reports "abandoned" but may still be payable.
        FakeHttpClient client = new FakeHttpClient();
        client.responseBody = "{\"status\":true,\"data\":{\"status\":\"abandoned\",\"amount\":10000,\"currency\":\"NGN\"}}";
        StatusResult result = adapterWith(client).queryStatus("pv-test-001").join();
        assertEquals("unknown", result.status());
    }

    @Test
    void queryStatusUnknownForPending() {
        FakeHttpClient client = new FakeHttpClient();
        client.responseBody = "{\"status\":true,\"data\":{\"status\":\"pending\",\"amount\":10000,\"currency\":\"NGN\"}}";
        StatusResult result = adapterWith(client).queryStatus("pv-test-001").join();
        assertEquals("unknown", result.status());
    }

    @Test
    void webhookValidSignature() throws Exception {
        String secret = "sk_test_fake";
        String body = "{\"event\":\"charge.success\",\"data\":{\"reference\":\"pv-test-001\"}}";
        Mac mac = Mac.getInstance("HmacSHA512");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
        String signature = HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)))
                .toLowerCase(java.util.Locale.ROOT);

        FakeHttpClient client = new FakeHttpClient();
        client.failWith = new RuntimeException("no HTTP expected");
        WebhookVerification result = adapterWith(client)
                .verifyWebhook(body.getBytes(StandardCharsets.UTF_8),
                        Map.of("x-paystack-signature", signature)).join();
        assertTrue(result.verified());
        assertEquals("charge.success", result.eventType());
    }

    @Test
    void webhookInvalidSignature() {
        String body = "{\"event\":\"charge.success\"}";
        FakeHttpClient client = new FakeHttpClient();
        client.failWith = new RuntimeException("no HTTP expected");
        WebhookVerification result = adapterWith(client)
                .verifyWebhook(body.getBytes(StandardCharsets.UTF_8),
                        Map.of("x-paystack-signature", "deadbeef")).join();
        assertFalse(result.verified());
        assertEquals(ProviderErrorKind.AUTHENTICATION, result.error().kind());
    }

    @Test
    void webhookMissingSignature() {
        FakeHttpClient client = new FakeHttpClient();
        client.failWith = new RuntimeException("no HTTP expected");
        WebhookVerification result = adapterWith(client)
                .verifyWebhook("{}".getBytes(StandardCharsets.UTF_8), Map.of()).join();
        assertFalse(result.verified());
    }

    @Test
    void capabilitiesDeclared() {
        FakeHttpClient client = new FakeHttpClient();
        client.failWith = new RuntimeException("no HTTP expected");
        PaystackAdapter adapter = adapterWith(client);
        assertTrue(adapter.capabilities().initiate());
        assertTrue(adapter.capabilities().statusQuery());
        assertTrue(adapter.capabilities().webhookVerification());
        assertFalse(adapter.capabilities().refund());
    }
}
