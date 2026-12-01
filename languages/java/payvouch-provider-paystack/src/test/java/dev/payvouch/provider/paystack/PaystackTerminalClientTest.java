package dev.payvouch.provider.paystack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Paystack Terminal client tests (fake HTTP, no network). */
class PaystackTerminalClientTest {

    private static PaystackTerminalClient client(FakeHttpClient http) {
        return new PaystackTerminalClient(new PaystackOptions("sk_test_x", null,
                "https://paystack.test", "http://localhost", null, null), http);
    }

    @Test
    void createPaymentRequestReturnsIdAndOfflineReference() {
        FakeHttpClient http = new FakeHttpClient();
        http.responseBody = "{\"status\":true,\"data\":{\"id\":6304434,\"offline_reference\":\"4634336304434\"}}";
        var result = client(http).createPaymentRequest("CUS_123", 5000, "NGN", "test").join();
        assertNotNull(result);
        assertEquals(6304434L, result.id());
        assertEquals("4634336304434", result.offlineReference());
        assertTrue(http.lastUrl.contains("paymentrequest"));
    }

    @Test
    void checkPresenceReturnsOnlineAndAvailable() {
        FakeHttpClient http = new FakeHttpClient();
        http.responseBody = "{\"status\":true,\"data\":{\"online\":true,\"available\":true}}";
        var result = client(http).checkPresence("TERM_123").join();
        assertNotNull(result);
        assertTrue(result.online());
        assertTrue(result.available());
    }

    @Test
    void pushToTerminalSendsInvoiceEvent() {
        FakeHttpClient http = new FakeHttpClient();
        http.responseBody = "{\"status\":true,\"data\":{\"id\":\"evt_123\"}}";
        String result = client(http).pushToTerminal("TERM_123", 6304434, "4634336304434").join();
        assertEquals("evt_123", result);
        assertTrue(http.lastUrl.contains("terminal/TERM_123/event"));
        assertTrue(http.lastBody.contains("invoice"));
        assertTrue(http.lastBody.contains("process"));
        assertTrue(http.lastBody.contains("4634336304434"));
    }

    @Test
    void checkEventStatusReturnsDelivered() {
        FakeHttpClient http = new FakeHttpClient();
        http.responseBody = "{\"status\":true,\"data\":{\"delivered\":true}}";
        Boolean result = client(http).checkEventStatus("TERM_123", "evt_123").join();
        assertTrue(result);
    }

    @Test
    void httpErrorReturnsNull() {
        FakeHttpClient http = new FakeHttpClient();
        http.status = 400;
        var result = client(http).checkPresence("TERM_123").join();
        assertNull(result);
    }
}
