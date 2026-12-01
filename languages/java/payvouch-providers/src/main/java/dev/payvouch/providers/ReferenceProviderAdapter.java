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
 * Reference ProviderAdapter over HTTP. No retries, no redirects for writes, per-call deadline.
 * Secrets come only through SecretSource. Labelled reference implementation; real providers
 * need their own reviewed profile before being enabled.
 */
public final class ReferenceProviderAdapter implements ProviderAdapter {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final HttpClient http;
    private final URI baseUri;
    private final SecretSource secrets;
    private final String webhookSecretName;

    public ReferenceProviderAdapter(String baseUrl, SecretSource secrets,
                                    String webhookSecretName, Duration timeout) {
        // No retry, no redirect for writes.
        this.http = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(timeout)
                .build();
        this.baseUri = URI.create(baseUrl.endsWith("/") ? baseUrl : baseUrl + "/");
        this.secrets = secrets;
        this.webhookSecretName = webhookSecretName;
    }

    public ReferenceProviderAdapter(String baseUrl, SecretSource secrets) {
        this(baseUrl, secrets, "webhook-secret", Duration.ofSeconds(10));
    }

    @Override
    public String providerId() {
        return "reference";
    }

    @Override
    public ProviderCapabilities capabilities() {
        return new ProviderCapabilities(true, true, true);
    }

    @Override
    public CompletableFuture<InitiateResult> initiate(InitiateRequest request) {
        try {
            ObjectNode payload = MAPPER.createObjectNode();
            payload.put("reference", request.providerRequestRef());
            payload.put("amountMinor", request.amount().minorUnits());
            payload.put("currency", request.amount().currency().code());
            payload.put("payer", request.payerRef());
            payload.put("payee", request.payeeRef());
            payload.put("purpose", request.purpose());
            payload.set("methods", MAPPER.valueToTree(request.methods()));
            if (request.expiresAt() != null) payload.put("expiresAt", request.expiresAt().toString());

            HttpRequest httpRequest = HttpRequest.newBuilder(baseUri.resolve("initiate"))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(payload)))
                    .build();
            return http.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                    .thenApply(resp -> {
                        // Non-2xx is an unclear answer, never a definitive rejection.
                        if (resp.statusCode() < 200 || resp.statusCode() >= 300)
                            return InitiateResult.fail(new ProviderError(
                                    dev.payvouch.core.providers.ProviderErrorKind.TIMEOUT, null,
                                    "provider returned HTTP " + resp.statusCode()));
                        return mapInitiate(resp.body());
                    })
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
        HttpRequest httpRequest = HttpRequest.newBuilder(baseUri.resolve("status/" + encoded))
                .timeout(Duration.ofSeconds(10))
                .GET().build();
        return http.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                .thenApply(resp -> {
                    if (resp.statusCode() < 200 || resp.statusCode() >= 300)
                        return new StatusResult("unknown", null, new ProviderError(
                                dev.payvouch.core.providers.ProviderErrorKind.TIMEOUT, null,
                                "provider returned HTTP " + resp.statusCode()));
                    return mapStatus(resp.body());
                })
                .exceptionally(ex -> new StatusResult("unknown", null,
                        new ProviderError(dev.payvouch.core.providers.ProviderErrorKind.TIMEOUT, null, ex.getMessage())));
    }

    @Override
    public CompletableFuture<WebhookVerification> verifyWebhook(byte[] rawBody, Map<String, String> headers) {
        String provided = headers.get("x-fake-signature");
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

    /** Return endpoint: ignores result parameters and verifies server-side. */
    public CompletableFuture<StatusResult> handleReturn(String providerRequestRef) {
        return queryStatus(providerRequestRef);
    }

    public static InitiateResult mapInitiate(String json) {
        try {
            if (json == null || json.isBlank())
                return InitiateResult.fail(new ProviderError(
                        dev.payvouch.core.providers.ProviderErrorKind.TIMEOUT, null, "empty response"));
            JsonNode root = MAPPER.readTree(json);
            boolean accepted = root.path("accepted").asBoolean(false);
            if (!accepted) {
                JsonNode error = root.path("error");
                String code = error.path("code").isTextual() ? error.path("code").asText() : null;
                String message = error.path("message").isTextual() ? error.path("message").asText() : "provider rejected";
                return InitiateResult.fail(ProviderError.fromProviderCode(code, message));
            }
            String providerRef = root.path("providerRef").isTextual() ? root.path("providerRef").asText() : null;
            NextAction nextAction = null;
            JsonNode na = root.path("nextAction");
            if (na.path("kind").asText("").equals("redirect")) {
                String url = na.path("url").asText("");
                Instant expires = Instant.now().plusSeconds(600);
                if (na.path("expiresAt").isTextual()) {
                    try { expires = Instant.parse(na.path("expiresAt").asText()); } catch (Exception ignored) { }
                }
                nextAction = new NextAction("redirect", url, expires);
            }
            return InitiateResult.ok(providerRef, nextAction);
        } catch (Exception e) {
            // Unclear answer (e.g. lost response, empty body): Timeout, never failure.
            return InitiateResult.fail(new ProviderError(
                    dev.payvouch.core.providers.ProviderErrorKind.TIMEOUT, null, e.getMessage()));
        }
    }

    public static StatusResult mapStatus(String json) {
        try {
            if (json == null || json.isBlank())
                return new StatusResult("unknown", null, new ProviderError(
                        dev.payvouch.core.providers.ProviderErrorKind.TIMEOUT, null, "empty response"));
            JsonNode root = MAPPER.readTree(json);
            String status = root.path("status").isTextual() ? root.path("status").asText() : "unknown";
            String providerRef = root.path("providerRef").isTextual() ? root.path("providerRef").asText() : null;
            Long amount = root.path("amountMinor").isNumber() ? root.path("amountMinor").asLong() : null;
            String currency = root.path("currency").isTextual() ? root.path("currency").asText() : null;
            return new StatusResult(status, providerRef, null, amount, currency);
        } catch (Exception e) {
            return new StatusResult("unknown", null, new ProviderError(
                    dev.payvouch.core.providers.ProviderErrorKind.TIMEOUT, null, e.getMessage()));
        }
    }
}
