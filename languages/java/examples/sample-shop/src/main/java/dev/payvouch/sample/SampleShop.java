package dev.payvouch.sample;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.webhooks.WebhookSignatureVerifier;
import dev.payvouch.provider.paystack.PaystackAdapter;
import dev.payvouch.provider.paystack.PaystackOptions;
import dev.payvouch.provider.paystack.PaystackWebhookVerifier;
import dev.payvouch.providers.ProviderProfileLoader;
import dev.payvouch.providers.ReferenceProviderAdapter;
import dev.payvouch.spring.ChargeRequest;
import dev.payvouch.spring.PayVouchController;
import dev.payvouch.spring.PayVouchOptions;
import dev.payvouch.storage.postgres.OperationStore;
import dev.payvouch.storage.postgres.PayVouchFacade;
import dev.payvouch.storage.postgres.WebhookInbox;
import dev.payvouch.testing.FakeProviderServer;
import dev.payvouch.testing.FakeWebhookVerifier;
import dev.payvouch.testing.StaticSecretSource;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;

/**
 * Sample shop — port of languages/dotnet/samples/SampleShop/Program.cs.
 * Wires PayVouch with either the real Paystack adapter (sandbox keys from env)
 * or the labelled fake provider, then serves the PayVouch endpoints on a
 * minimal JDK HTTP server. In a servlet deployment, PayVouchSecurityFilter and
 * PayVouchAutoConfiguration provide the same wiring declaratively.
 *
 * Env: PAYVOUCH_CONN, PAYVOUCH_TENANT_ID, PAYVOUCH_PROVIDER (fake|paystack),
 *      PAYVOUCH_API_KEY, PAYVOUCH_PROFILE_PATH, PAYVOUCH_PORT.
 */
public final class SampleShop {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static void main(String[] args) throws Exception {
        String conn = env("PAYVOUCH_CONN",
                "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only;Database=payvouch");
        UUID tenantId = UUID.fromString(env("PAYVOUCH_TENANT_ID", UUID.randomUUID().toString()));
        String providerName = env("PAYVOUCH_PROVIDER", "fake");

        ProviderAdapter adapter;
        WebhookSignatureVerifier verifier;
        ProviderProfile profile;

        if ("paystack".equalsIgnoreCase(providerName)) {
            PaystackOptions options = PaystackOptions.fromEnvironment();
            adapter = new PaystackAdapter(options);
            verifier = new PaystackWebhookVerifier(options.secretKey());
            String profilePath = env("PAYVOUCH_PROFILE_PATH",
                    "../../conformance/provider-profiles/paystack/profile.yaml");
            profile = ProviderProfileLoader.loadFile(profilePath);
            System.out.println("PayVouch: provider=paystack (sandbox) profile=" + profilePath);
        } else {
            FakeProviderServer fake = new FakeProviderServer();
            fake.start();
            adapter = new ReferenceProviderAdapter(fake.baseUrl(),
                    new StaticSecretSource(Map.of("webhook-secret", "test-webhook-secret")));
            verifier = new FakeWebhookVerifier("test-webhook-secret");
            profile = new ProviderProfile("fake", 1, false, false, Map.of());
            System.out.println("PayVouch: provider=fake");
        }

        String apiKey = env("PAYVOUCH_API_KEY", null);
        if (apiKey == null || apiKey.isEmpty())
            System.out.println("WARNING: PAYVOUCH_API_KEY not set — charge/status endpoints are "
                    + "UNAUTHENTICATED. Set it before exposing this app.");

        PayVouchOptions options = new PayVouchOptions(tenantId, conn, profile, apiKey);
        PayVouchFacade facade = new PayVouchFacade(conn);
        OperationStore operations = new OperationStore(conn);
        WebhookInbox inbox = new WebhookInbox(conn, operations);
        PayVouchController controller = new PayVouchController(options, facade, inbox, adapter, verifier);

        int port = Integer.parseInt(env("PAYVOUCH_PORT", "8080"));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/payvouch/charge", ex -> handleCharge(controller, ex));
        server.createContext("/payvouch/operations/", ex -> handleStatus(controller, ex));
        server.createContext("/payvouch/webhooks/", ex -> handleWebhook(controller, ex));
        server.createContext("/health", ex -> respond(ex, 200, "ok"));
        server.createContext("/payment-success",
                ex -> respond(ex, 200, "Payment received. You can close this page."));
        server.start();
        System.out.println("PayVouch sample shop listening on http://localhost:" + port);
    }

    private static void handleCharge(PayVouchController c, HttpExchange ex) throws IOException {
        try {
            ChargeRequest body = MAPPER.readValue(ex.getRequestBody().readAllBytes(), ChargeRequest.class);
            respondAsync(ex, c.charge(body, toSpringHeaders(ex)));
        } catch (Exception e) {
            respond(ex, 400, Map.of("error", "invalid_request"));
        }
    }

    private static void handleStatus(PayVouchController c, HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String publicRef = path.substring("/payvouch/operations/".length());
        respondAsync(ex, c.getStatus(publicRef, toSpringHeaders(ex)));
    }

    private static void handleWebhook(PayVouchController c, HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        String providerId = path.substring("/payvouch/webhooks/".length());
        byte[] raw = ex.getRequestBody().readAllBytes();
        respondAsync(ex, c.webhook(providerId, raw, toSpringHeaders(ex)));
    }

    private static void respondAsync(HttpExchange ex, CompletableFuture<ResponseEntity<?>> future)
            throws IOException {
        ResponseEntity<?> res = future.join();
        int code = res.getStatusCode().value();
        Object body = res.getBody();
        if (body == null) {
            respond(ex, code, "");
        } else if (body instanceof String s) {
            respond(ex, code, s);
        } else {
            respond(ex, code, MAPPER.writeValueAsString(body));
        }
    }

    private static void respond(HttpExchange ex, int code, Object body) throws IOException {
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static HttpHeaders toSpringHeaders(HttpExchange ex) {
        HttpHeaders headers = new HttpHeaders();
        ex.getRequestHeaders().forEach((k, v) -> headers.put(k, v));
        return headers;
    }

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v != null && !v.isEmpty() ? v : fallback;
    }
}
