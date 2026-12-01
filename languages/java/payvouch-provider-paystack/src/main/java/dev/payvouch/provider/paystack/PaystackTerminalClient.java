package dev.payvouch.provider.paystack;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.CompletableFuture;

/**
 * PV-XX: Paystack Terminal client — push payment requests to physical POS devices.
 * Flow (per https://paystack.com/docs/terminal/push-payment-requests/, read 2026-11-29):
 *   1. POST /paymentrequest — create invoice (customer, amount, description/line_items)
 *   2. GET  /terminal/{id}/presence — check online + available
 *   3. POST /terminal/{id}/event — push {type:"invoice", action:"process", data:{id, reference:offline_reference}}
 *   4. GET  /terminal/{id}/event/{event_id} — confirm delivery (within 48h)
 *   5. Webhooks: charge.success (payment), paymentrequest.success/pending, invoice.payment_failed
 * Requires a physical terminal (Registered Business, Nigeria). No terminal = cannot live-test.
 */
public final class PaystackTerminalClient {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpClient http;
    private final URI baseUri;
    private final String secretKey;

    public PaystackTerminalClient(PaystackOptions options, HttpClient httpClient) {
        this.http = httpClient != null ? httpClient : HttpClient.newBuilder()
                .connectTimeout(options.timeout()).build();
        this.baseUri = URI.create(options.baseUrl().endsWith("/")
                ? options.baseUrl() : options.baseUrl() + "/");
        this.secretKey = options.secretKey();
    }

    public PaystackTerminalClient(PaystackOptions options) {
        this(options, null);
    }

    private HttpRequest.Builder authed(URI uri) {
        return HttpRequest.newBuilder(uri)
                .header("Authorization", "Bearer " + secretKey)
                .header("Content-Type", "application/json");
    }

    /** Creates a payment request (invoice). Returns (id, offlineReference) or null. */
    public CompletableFuture<PaymentRequestResult> createPaymentRequest(
            String customerCode, long amountMinor, String currency, String description) {
        try {
            ObjectNode body = MAPPER.createObjectNode();
            body.put("customer", customerCode);
            body.put("amount", amountMinor);
            body.put("currency", currency);
            body.put("description", description);
            HttpRequest request = authed(baseUri.resolve("paymentrequest"))
                    .timeout(java.time.Duration.ofSeconds(30))
                    .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)))
                    .build();
            return http.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .thenApply(resp -> {
                        if (resp.statusCode() < 200 || resp.statusCode() >= 300) return null;
                        try {
                            JsonNode data = MAPPER.readTree(resp.body()).path("data");
                            long id = data.path("id").asLong();
                            String offlineRef = data.path("offline_reference").asText("");
                            return new PaymentRequestResult(id, offlineRef);
                        } catch (Exception e) {
                            return null;
                        }
                    });
        } catch (Exception e) {
            return CompletableFuture.completedFuture(null);
        }
    }

    /** Checks terminal presence. Returns (online, available) or null on error. */
    public CompletableFuture<PresenceResult> checkPresence(String terminalId) {
        HttpRequest request = authed(baseUri.resolve("terminal/" + terminalId + "/presence"))
                .timeout(java.time.Duration.ofSeconds(30)).GET().build();
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(resp -> {
                    if (resp.statusCode() < 200 || resp.statusCode() >= 300) return null;
                    try {
                        JsonNode data = MAPPER.readTree(resp.body()).path("data");
                        return new PresenceResult(data.path("online").asBoolean(),
                                data.path("available").asBoolean());
                    } catch (Exception e) {
                        return null;
                    }
                });
    }

    /** Pushes a payment request to the terminal. Returns event id or null. */
    public CompletableFuture<String> pushToTerminal(String terminalId, long paymentRequestId,
                                                    String offlineReference) {
        try {
            ObjectNode data = MAPPER.createObjectNode();
            data.put("id", paymentRequestId);
            data.put("reference", offlineReference);
            ObjectNode body = MAPPER.createObjectNode();
            body.put("type", "invoice");
            body.put("action", "process");
            body.set("data", data);
            HttpRequest request = authed(baseUri.resolve("terminal/" + terminalId + "/event"))
                    .timeout(java.time.Duration.ofSeconds(30))
                    .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)))
                    .build();
            return http.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                    .thenApply(resp -> {
                        if (resp.statusCode() < 200 || resp.statusCode() >= 300) return null;
                        try {
                            return MAPPER.readTree(resp.body()).path("data").path("id").asText(null);
                        } catch (Exception e) {
                            return null;
                        }
                    });
        } catch (Exception e) {
            return CompletableFuture.completedFuture(null);
        }
    }

    /** Checks event delivery status. Returns delivered or null. */
    public CompletableFuture<Boolean> checkEventStatus(String terminalId, String eventId) {
        HttpRequest request = authed(baseUri.resolve("terminal/" + terminalId + "/event/" + eventId))
                .timeout(java.time.Duration.ofSeconds(30)).GET().build();
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .thenApply(resp -> {
                    if (resp.statusCode() < 200 || resp.statusCode() >= 300) return null;
                    try {
                        return MAPPER.readTree(resp.body()).path("data").path("delivered").asBoolean();
                    } catch (Exception e) {
                        return null;
                    }
                });
    }

    /** Result of createPaymentRequest: (id, offlineReference). */
    public record PaymentRequestResult(long id, String offlineReference) { }

    /** Result of checkPresence: (online, available). */
    public record PresenceResult(boolean online, boolean available) { }
}
