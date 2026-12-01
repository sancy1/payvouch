package dev.payvouch.providers;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.InitiateResult;
import dev.payvouch.core.providers.NextAction;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderCapabilities;
import dev.payvouch.core.providers.ProviderError;
import dev.payvouch.core.providers.StatusResult;
import dev.payvouch.core.providers.WebhookVerification;
import dev.payvouch.core.security.SecretSource;
import dev.payvouch.core.security.SecretString;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Second provider adapter (P3.3-S2). FAKE provider, labelled as such.
 * Proves the core is provider-neutral: same contract, different webhook scheme
 * (x-fake2-signature, HMAC-SHA256) and different endpoint paths (/v2/*).
 * Separate credentials per provider (webhook secret name differs).
 */
public final class FakeProviderAdapter implements ProviderAdapter {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpClient http;
    private final URI baseUri;
    private final SecretSource secrets;
    private final String webhookSecretName;

    public FakeProviderAdapter(String baseUrl, SecretSource secrets,
                               String webhookSecretName, Duration timeout) {
        this.http = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(timeout)
                .build();
        this.baseUri = URI.create(baseUrl.endsWith("/") ? baseUrl : baseUrl + "/");
        this.secrets = secrets;
        this.webhookSecretName = webhookSecretName;
    }

    public FakeProviderAdapter(String baseUrl, SecretSource secrets) {
        this(baseUrl, secrets, "fake2-webhook-secret", Duration.ofSeconds(10));
    }

    @Override
    public String providerId() {
        return "fake2";
    }

    @Override
    public ProviderCapabilities capabilities() {
        return new ProviderCapabilities(true, true, true);
    }

    @Override
    public CompletableFuture<InitiateResult> initiate(InitiateRequest request) {
        try {
            ObjectNode payload = MAPPER.createObjectNode();
            payload.put("op_ref", request.providerRequestRef());
            payload.put("amount", request.amount().minorUnits());
            payload.put("currency", request.amount().currency().code());
            payload.put("payer_ref", request.payerRef());
            payload.put("payee_ref", request.payeeRef());
            payload.put("purpose", request.purpose());
            payload.set("methods", MAPPER.valueToTree(request.methods()));
            if (request.expiresAt() != null) payload.put("expires_at", request.expiresAt().toString());

            HttpRequest httpRequest = HttpRequest.newBuilder(baseUri.resolve("v2/initiate"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(payload)))
                    .build();
            return http.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                    .thenApply(resp -> mapInitiate(resp.body()))
                    .exceptionally(ex -> new InitiateResult(false, null,
                            new ProviderError(dev.payvouch.core.providers.ProviderErrorKind.TIMEOUT,
                                    null, ex.getMessage())));
        } catch (Exception e) {
            return CompletableFuture.completedFuture(new InitiateResult(false, null,
                    new ProviderError(dev.payvouch.core.providers.ProviderErrorKind.TIMEOUT, null, e.getMessage())));
        }
    }

    @Override
    public CompletableFuture<StatusResult> queryStatus(String providerRequestRef) {
        String encoded = URLEncoder.encode(providerRequestRef, StandardCharsets.UTF_8);
        HttpRequest httpRequest = HttpRequest.newBuilder(baseUri.resolve("v2/status/" + encoded))
                .timeout(Duration.ofSeconds(10))
                .GET().build();
        return http.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                .thenApply(resp -> mapStatus(resp.body()))
                .exceptionally(ex -> new StatusResult("unknown", null,
                        new ProviderError(dev.payvouch.core.providers.ProviderErrorKind.TIMEOUT, null, ex.getMessage())));
    }

    @Override
    public CompletableFuture<WebhookVerification> verifyWebhook(byte[] rawBody, Map<String, String> headers) {
        // Different scheme: x-fake2-signature header, HMAC-SHA256.
        String provided = headers.get("x-fake2-signature");
        if (provided == null)
            return CompletableFuture.completedFuture(WebhookVerification.fail(new ProviderError(
                    dev.payvouch.core.providers.ProviderErrorKind.AUTHENTICATION, null, "missing signature header")));
        return secrets.get(webhookSecretName).thenApply(secret -> {
            try {
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(secret.reveal().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
                String expected = HexFormat.of().formatHex(mac.doFinal(rawBody));
                byte[] expectedBytes = expected.getBytes(StandardCharsets.US_ASCII);
                byte[] providedBytes = provided.toLowerCase(java.util.Locale.ROOT)
                        .getBytes(StandardCharsets.US_ASCII);
                boolean ok = expectedBytes.length == providedBytes.length
                        && java.security.MessageDigest.isEqual(expectedBytes, providedBytes);
                return ok ? WebhookVerification.ok(null)
                        : WebhookVerification.fail(new ProviderError(
                                dev.payvouch.core.providers.ProviderErrorKind.AUTHENTICATION, null, "signature mismatch"));
            } catch (Exception e) {
                return WebhookVerification.fail(new ProviderError(
                        dev.payvouch.core.providers.ProviderErrorKind.AUTHENTICATION, null, e.getMessage()));
            }
        });
    }

    /** Return endpoint: verifies server-side. */
    public CompletableFuture<StatusResult> handleReturn(String providerRequestRef) {
        return queryStatus(providerRequestRef);
    }

    public static InitiateResult mapInitiate(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            boolean ok = root.path("ok").asBoolean(false);
            if (!ok) {
                JsonNode errorCode = root.path("error_code");
                String code = errorCode.path("code").isTextual() ? errorCode.path("code").asText() : null;
                String message = errorCode.path("message").isTextual() ? errorCode.path("message").asText() : "provider rejected";
                return InitiateResult.fail(ProviderError.fromProviderCode(code, message));
            }
            String providerRef = root.path("ref").isTextual() ? root.path("ref").asText() : null;
            NextAction nextAction = null;
            JsonNode na = root.path("next");
            if (na.path("type").asText("").equals("redirect")) {
                String url = na.path("url").asText("");
                Instant expires = Instant.now().plusSeconds(600);
                if (na.path("expires").isTextual()) {
                    try { expires = Instant.parse(na.path("expires").asText()); } catch (Exception ignored) { }
                }
                nextAction = new NextAction("redirect", url, expires);
            }
            return InitiateResult.ok(providerRef, nextAction);
        } catch (Exception e) {
            return InitiateResult.fail(new ProviderError(
                    dev.payvouch.core.providers.ProviderErrorKind.UNKNOWN, null, e.getMessage()));
        }
    }

    public static StatusResult mapStatus(String json) {
        try {
            JsonNode root = MAPPER.readTree(json);
            String status = root.path("state").isTextual() ? root.path("state").asText() : "unknown";
            String providerRef = root.path("ref").isTextual() ? root.path("ref").asText() : null;
            Long amount = root.path("amount").isNumber() ? root.path("amount").asLong() : null;
            String currency = root.path("currency").isTextual() ? root.path("currency").asText() : null;
            return new StatusResult(status, providerRef, null, amount, currency);
        } catch (Exception e) {
            return new StatusResult("unknown", null, new ProviderError(
                    dev.payvouch.core.providers.ProviderErrorKind.UNKNOWN, null, e.getMessage()));
        }
    }
}
