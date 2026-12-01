package dev.payvouch.testing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLEncoder;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Serves the fake provider over HTTP for contract tests. Labelled fake everywhere.
 * Endpoints: POST /initiate, GET /status/{ref}, POST /webhook.
 */
public final class FakeProviderServer implements AutoCloseable {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpServer server;
    private final Map<String, Queue<FakeBehaviour>> scripts = new ConcurrentHashMap<>();
    private volatile FakeBehaviour defaultBehaviour = FakeBehaviour.Accept;

    public FakeProviderServer() throws IOException {
        int port = findFreePort();
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        this.server.createContext("/", this::handle);
        this.server.setExecutor(Executors.newCachedThreadPool());
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port();
    }

    public void start() {
        server.start();
    }

    /** Script the behaviour for a reference. Last scripted behaviour repeats. */
    public void script(String reference, FakeBehaviour... behaviours) {
        Queue<FakeBehaviour> queue = new java.util.concurrent.ConcurrentLinkedQueue<>();
        for (FakeBehaviour b : behaviours) queue.add(b);
        scripts.put(reference, queue);
    }

    public void setDefault(FakeBehaviour behaviour) {
        this.defaultBehaviour = behaviour;
    }

    private FakeBehaviour nextBehaviour(String reference, boolean consume) {
        Queue<FakeBehaviour> queue = scripts.get(reference);
        if (queue != null && !queue.isEmpty()) {
            FakeBehaviour next = queue.peek();
            if (consume) queue.poll();
            if (queue.isEmpty()) scripts.remove(reference);
            return next;
        }
        return defaultBehaviour;
    }

    private void handle(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if ("POST".equals(method) && "/initiate".equals(path)) {
                handleInitiate(exchange);
            } else if ("GET".equals(method) && path.startsWith("/status/")) {
                handleStatus(exchange, path.substring("/status/".length()));
            } else if ("POST".equals(method) && "/webhook".equals(path)) {
                handleWebhook(exchange);
            } else {
                exchange.sendResponseHeaders(404, -1);
            }
        } catch (Exception e) {
            try { exchange.sendResponseHeaders(500, -1); } catch (Exception ignored) { }
        } finally {
            exchange.close();
        }
    }

    private void handleInitiate(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        JsonNode root = MAPPER.readTree(body);
        String reference = root.path("reference").asText("");

        switch (nextBehaviour(reference, true)) {
            case Delay -> {
                try { Thread.sleep(30_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                writeJson(exchange, 200, "{\"accepted\":true,\"providerRef\":\"fake-" + reference + "\"}");
            }
            case LoseResponse, AcceptThenLoseResponse -> {
                // Provider may have accepted; the response is lost. Empty 200 -> client cannot parse -> Unknown.
                exchange.sendResponseHeaders(200, 0);
            }
            case Reject -> writeJson(exchange, 200,
                    "{\"accepted\":false,\"error\":{\"kind\":\"Rejected\",\"code\":\"fake_decline\",\"message\":\"fake declined\"}}");
            case Redirect -> {
                String url = baseUrl() + "/pay?ref=" + URLEncoder.encode(reference, StandardCharsets.UTF_8);
                writeJson(exchange, 200, "{\"accepted\":true,\"providerRef\":\"fake-" + reference
                        + "\",\"nextAction\":{\"kind\":\"redirect\",\"url\":\"" + url
                        + "\",\"expiresAt\":\"" + Instant.now().plusSeconds(600) + "\"}}");
            }
            default -> writeJson(exchange, 200,
                    "{\"accepted\":true,\"providerRef\":\"fake-" + reference + "\"}");
        }
    }

    private void handleStatus(com.sun.net.httpserver.HttpExchange exchange, String reference) throws IOException {
        String status = switch (nextBehaviour(reference, false)) {
            case Reject -> "rejected";
            case NotFound -> "not_found";
            default -> "accepted";
        };
        writeJson(exchange, 200, "{\"status\":\"" + status + "\",\"providerRef\":\"fake-" + reference
                + "\",\"amountMinor\":10000,\"currency\":\"NGN\"}");
    }

    private void handleWebhook(com.sun.net.httpserver.HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec("test-webhook-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String signature = java.util.HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
            exchange.getResponseHeaders().add("x-fake-signature", signature);
        } catch (Exception ignored) { }
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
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
}
