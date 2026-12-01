package dev.payvouch.testing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

/**
 * Simulates the Paystack Terminal API for development and contract tests — NO hardware needed.
 * Emulates: POST /paymentrequest, GET /terminal/{id}/presence, POST /terminal/{id}/event,
 * GET /terminal/{id}/event/{eventId}. A "customer" completes the payment after a configurable
 * delay (default 2s) or when completePayment() is called manually.
 * Labelled fake/simulator — never represents a real Paystack terminal.
 * Spec: https://paystack.com/docs/terminal/push-payment-requests/ (read 2026-11-29)
 */
public final class PaystackTerminalSimulator implements AutoCloseable {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpServer server;
    private final Map<Long, PaymentRequest> requests = new ConcurrentHashMap<>();
    private final Map<String, TerminalEvent> events = new ConcurrentHashMap<>();
    private final Object gate = new Object();
    private long nextId = 1000;

    private final String terminalId;
    private volatile Duration paymentDelay;
    private volatile boolean terminalOnline = true;
    private volatile boolean terminalAvailable = true;

    public PaystackTerminalSimulator(String terminalId, Duration paymentDelay) throws IOException {
        this.terminalId = terminalId != null ? terminalId : "TERM_SIM_001";
        this.paymentDelay = paymentDelay != null ? paymentDelay : Duration.ofSeconds(2);
        int port = findFreePort();
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        this.server.createContext("/", this::handle);
        this.server.setExecutor(Executors.newCachedThreadPool());
    }

    public PaystackTerminalSimulator() throws IOException {
        this("TERM_SIM_001", null);
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port();
    }

    public String terminalId() {
        return terminalId;
    }

    public Duration paymentDelay() {
        return paymentDelay;
    }

    public void setPaymentDelay(Duration delay) {
        this.paymentDelay = delay;
    }

    public boolean terminalOnline() {
        return terminalOnline;
    }

    public void setTerminalOnline(boolean online) {
        this.terminalOnline = online;
    }

    public boolean terminalAvailable() {
        return terminalAvailable;
    }

    public void setTerminalAvailable(boolean available) {
        this.terminalAvailable = available;
    }

    public void start() {
        server.start();
    }

    /** Manually completes the oldest pending payment request (simulates customer tap). */
    public boolean completePayment() {
        synchronized (gate) {
            PaymentRequest pending = requests.values().stream()
                    .filter(r -> "pending".equals(r.status)).findFirst().orElse(null);
            if (pending == null) return false;
            pending.status = "success";
            pending.paid = true;
            return true;
        }
    }

    /** Fails the oldest pending payment request. */
    public boolean failPayment() {
        synchronized (gate) {
            PaymentRequest pending = requests.values().stream()
                    .filter(r -> "pending".equals(r.status)).findFirst().orElse(null);
            if (pending == null) return false;
            pending.status = "failed";
            return true;
        }
    }

    private void handle(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();

            if ("POST".equals(method) && "/paymentrequest".equals(path)) {
                handleCreatePaymentRequest(exchange);
            } else if ("GET".equals(method) && ("/terminal/" + terminalId + "/presence").equals(path)) {
                handlePresence(exchange);
            } else if ("POST".equals(method) && ("/terminal/" + terminalId + "/event").equals(path)) {
                handlePushEvent(exchange);
            } else if ("GET".equals(method) && path.startsWith("/terminal/" + terminalId + "/event/")) {
                handleEventStatus(exchange, path.substring(("/terminal/" + terminalId + "/event/").length()));
            } else {
                writeJson(exchange, 404, "{\"status\":false,\"message\":\"not found\"}");
            }
        } catch (Exception e) {
            try { exchange.sendResponseHeaders(500, -1); } catch (Exception ignored) { }
        } finally {
            exchange.close();
        }
    }

    private void handleCreatePaymentRequest(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        JsonNode root = MAPPER.readTree(body);
        long amount = root.path("amount").asLong(0);
        String currency = root.path("currency").asText("NGN");
        String description = root.path("description").asText("");
        String customer = root.path("customer").asText("");

        long id;
        PaymentRequest req;
        synchronized (gate) {
            id = ++nextId;
            req = new PaymentRequest(id, terminalId + id, amount, currency, description, customer);
            requests.put(id, req);
        }

        // Simulate async customer payment after delay.
        Duration delay = paymentDelay;
        Executors.newSingleThreadScheduledExecutor().schedule(() -> {
            synchronized (gate) {
                if ("pending".equals(req.status)) {
                    req.status = "success";
                    req.paid = true;
                }
            }
        }, delay.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);

        ObjectNode data = MAPPER.createObjectNode();
        data.put("id", id);
        data.put("offline_reference", req.offlineReference);
        data.put("amount", amount);
        data.put("currency", currency);
        data.put("description", description);
        data.put("customer", customer);
        data.put("status", "pending");
        data.put("paid", false);
        ObjectNode root2 = MAPPER.createObjectNode();
        root2.put("status", true);
        root2.put("message", "Payment request created");
        root2.set("data", data);
        writeJson(exchange, 200, MAPPER.writeValueAsString(root2));
    }

    private void handlePresence(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        ObjectNode data = MAPPER.createObjectNode();
        data.put("online", terminalOnline);
        data.put("available", terminalAvailable);
        ObjectNode root = MAPPER.createObjectNode();
        root.put("status", true);
        root.put("message", "Terminal status retrieved");
        root.set("data", data);
        writeJson(exchange, 200, MAPPER.writeValueAsString(root));
    }

    private void handlePushEvent(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        JsonNode root = MAPPER.readTree(body);
        JsonNode data = root.path("data");
        long id = data.path("id").asLong();
        String reference = data.path("reference").asText("");

        if (!requests.containsKey(id)) {
            writeJson(exchange, 400, "{\"status\":false,\"message\":\"payment request not found\"}");
            return;
        }

        String eventId = "evt_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        synchronized (gate) {
            events.put(eventId, new TerminalEvent(eventId, terminalId, id, reference, "delivered"));
        }

        ObjectNode dataOut = MAPPER.createObjectNode();
        dataOut.put("id", eventId);
        ObjectNode rootOut = MAPPER.createObjectNode();
        rootOut.put("status", true);
        rootOut.put("message", "Event sent to Terminal");
        rootOut.set("data", dataOut);
        writeJson(exchange, 200, MAPPER.writeValueAsString(rootOut));
    }

    private void handleEventStatus(com.sun.net.httpserver.HttpExchange exchange, String eventId) throws IOException {
        TerminalEvent evt;
        synchronized (gate) {
            evt = events.get(eventId);
        }
        if (evt == null) {
            writeJson(exchange, 404, "{\"status\":false,\"message\":\"event not found\"}");
            return;
        }
        ObjectNode data = MAPPER.createObjectNode();
        data.put("delivered", "delivered".equals(evt.delivered));
        ObjectNode root = MAPPER.createObjectNode();
        root.put("status", true);
        root.put("message", "Message Status Retrieved");
        root.set("data", data);
        writeJson(exchange, 200, MAPPER.writeValueAsString(root));
    }

    private void writeJson(com.sun.net.httpserver.HttpExchange exchange, int code, String json) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static int findFreePort() throws IOException {
        try (java.net.ServerSocket socket = new java.net.ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"))) {
            return socket.getLocalPort();
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private static final class PaymentRequest {
        final long id;
        final String offlineReference;
        final long amount;
        final String currency;
        final String description;
        final String customer;
        volatile String status = "pending";
        volatile boolean paid;

        PaymentRequest(long id, String offlineReference, long amount, String currency,
                       String description, String customer) {
            this.id = id;
            this.offlineReference = offlineReference;
            this.amount = amount;
            this.currency = currency;
            this.description = description;
            this.customer = customer;
        }
    }

    private record TerminalEvent(String id, String terminalId, long paymentRequestId,
                                 String reference, String delivered) { }
}
