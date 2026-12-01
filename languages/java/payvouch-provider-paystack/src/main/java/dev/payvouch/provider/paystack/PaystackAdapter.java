package dev.payvouch.provider.paystack;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.InitiateResult;
import dev.payvouch.core.providers.NextAction;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderCapabilities;
import dev.payvouch.core.providers.ProviderError;
import dev.payvouch.core.providers.ProviderErrorKind;
import dev.payvouch.core.providers.StatusResult;
import dev.payvouch.core.providers.WebhookVerification;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Paystack adapter (test mode first). Implements the provider contract against the
 * documented Paystack API: POST /transaction/initialize, GET /transaction/verify/:reference,
 * webhook HMAC-SHA512 signature in x-paystack-signature.
 * Facts verified against conformance/provider-profiles/paystack/profile.yaml.
 */
public final class PaystackAdapter implements ProviderAdapter {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final PaystackOptions options;
    private final HttpClient http;
    private final URI baseUri;

    public PaystackAdapter(PaystackOptions options, HttpClient httpClient) {
        this.options = options;
        this.http = httpClient != null ? httpClient : HttpClient.newBuilder()
                .connectTimeout(options.timeout()).build();
        this.baseUri = URI.create(options.baseUrl().endsWith("/")
                ? options.baseUrl() : options.baseUrl() + "/");
    }

    public PaystackAdapter(PaystackOptions options) {
        this(options, null);
    }

    @Override
    public String providerId() {
        return "paystack";
    }

    @Override
    public ProviderCapabilities capabilities() {
        return new ProviderCapabilities(true, true, true);
    }

    /**
     * Initializes a transaction. Returns the Paystack authorization URL as a redirect
     * NextAction. ProviderRef is the transaction reference (unique per integration).
     */
    @Override
    public CompletableFuture<InitiateResult> initiate(InitiateRequest request) {
        // Reference charset per profile: -, ., = and alphanumeric.
        if (!isValidReference(request.providerRequestRef()))
            return CompletableFuture.completedFuture(InitiateResult.fail(new ProviderError(
                    ProviderErrorKind.INVALID_REQUEST, "invalid_reference",
                    "ProviderRequestRef must match Paystack reference rules (alphanumeric, -, ., =).")));

        String email = resolvePayerEmail(request.payerRef());
        if (email == null)
            return CompletableFuture.completedFuture(InitiateResult.fail(new ProviderError(
                    ProviderErrorKind.INVALID_REQUEST, "missing_payer_email",
                    "Paystack initialize requires a payer email; PayerRef is not an email and no fallback is configured.")));

        try {
            ObjectNode payload = MAPPER.createObjectNode();
            payload.put("email", email);
            payload.put("amount", request.amount().minorUnits()); // Paystack expects kobo = minor units for NGN
            payload.put("currency", request.amount().currency().code());
            payload.put("reference", request.providerRequestRef());
            payload.put("callback_url", options.callbackUrl());

            HttpRequest httpRequest = HttpRequest.newBuilder(baseUri.resolve("transaction/initialize"))
                    .timeout(options.timeout())
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + options.secretKey())
                    .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(payload)))
                    .build();
            return http.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                    .thenApply(resp -> {
                        String body = resp.body();
                        if (resp.statusCode() < 200 || resp.statusCode() >= 300)
                            return InitiateResult.fail(mapHttpError(resp.statusCode(), body));
                        try {
                            JsonNode root = MAPPER.readTree(body);
                            if (!root.path("status").asBoolean(false)) {
                                String message = root.path("message").isTextual()
                                        ? root.path("message").asText() : "initialize failed";
                                return InitiateResult.fail(ProviderError.fromProviderCode(null, message));
                            }
                            JsonNode data = root.path("data");
                            String authorizationUrl = data.path("authorization_url").isTextual()
                                    ? data.path("authorization_url").asText() : null;
                            String reference = data.path("reference").isTextual()
                                    ? data.path("reference").asText() : request.providerRequestRef();
                            NextAction nextAction = authorizationUrl != null
                                    ? new NextAction("redirect", authorizationUrl,
                                            request.expiresAt() != null ? request.expiresAt()
                                                    : Instant.now().plusSeconds(1800))
                                    : null;
                            return InitiateResult.ok(reference, nextAction);
                        } catch (Exception e) {
                            return InitiateResult.fail(new ProviderError(
                                    ProviderErrorKind.UNKNOWN, null, e.getMessage()));
                        }
                    })
                    .exceptionally(ex -> new InitiateResult(false, null,
                            // Timeout: the provider may have accepted. This is Unknown, never failure.
                            new ProviderError(ProviderErrorKind.TIMEOUT, null, ex.getMessage())));
        } catch (Exception e) {
            return CompletableFuture.completedFuture(new InitiateResult(false, null,
                    new ProviderError(ProviderErrorKind.PROVIDER_UNAVAILABLE, null, e.getMessage())));
        }
    }

    /**
     * Verifies a transaction by reference. Maps Paystack status to the shared taxonomy:
     * success→accepted, failed→rejected, not-found→not_found, everything else→unknown.
     */
    @Override
    public CompletableFuture<StatusResult> queryStatus(String providerRequestRef) {
        String encoded = URLEncoder.encode(providerRequestRef, StandardCharsets.UTF_8);
        HttpRequest httpRequest = HttpRequest.newBuilder(baseUri.resolve("transaction/verify/" + encoded))
                .timeout(options.timeout())
                .header("Authorization", "Bearer " + options.secretKey())
                .GET().build();
        return http.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                .thenApply(resp -> {
                    String body = resp.body();
                    if (resp.statusCode() == 404)
                        return new StatusResult("not_found", null,
                                new ProviderError(ProviderErrorKind.NOT_FOUND, "not_found", "Transaction not found."));
                    if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                        ProviderError error = mapHttpError(resp.statusCode(), body);
                        return error.kind() == ProviderErrorKind.NOT_FOUND
                                ? new StatusResult("not_found", null, error)
                                : new StatusResult("unknown", null, error);
                    }
                    try {
                        JsonNode root = MAPPER.readTree(body);
                        if (!root.path("status").asBoolean(false)) {
                            String message = root.path("message").isTextual()
                                    ? root.path("message").asText() : "verify failed";
                            if (message.toLowerCase().contains("not found")
                                    || message.toLowerCase().contains("does not exist"))
                                return new StatusResult("not_found", null,
                                        new ProviderError(ProviderErrorKind.NOT_FOUND, "not_found", message));
                            return new StatusResult("unknown", null,
                                    ProviderError.fromProviderCode(null, message));
                        }
                        JsonNode data = root.path("data");
                        String txStatus = data.path("status").isTextual() ? data.path("status").asText() : null;
                        Long amount = data.path("amount").isNumber() ? data.path("amount").asLong() : null;
                        String currency = data.path("currency").isTextual() ? data.path("currency").asText() : null;
                        return switch (txStatus == null ? "" : txStatus) {
                            case "success" -> new StatusResult("accepted", providerRequestRef, null, amount, currency);
                            case "failed" -> new StatusResult("rejected", null,
                                    new ProviderError(ProviderErrorKind.REJECTED, "failed", "Transaction failed."),
                                    amount, currency);
                            // Sandbox-verified 2026-11-29: an initialized-but-unpaid transaction reports
                            // "abandoned" while the checkout may still be payable. Not conclusive -> unknown.
                            default -> new StatusResult("unknown", null,
                                    new ProviderError(ProviderErrorKind.UNKNOWN, txStatus,
                                            "Transaction status '" + txStatus + "' is inconclusive."),
                                    amount, currency);
                        };
                    } catch (Exception e) {
                        return new StatusResult("unknown", null,
                                new ProviderError(ProviderErrorKind.UNKNOWN, null, e.getMessage()));
                    }
                })
                .exceptionally(ex -> new StatusResult("unknown", null,
                        new ProviderError(ProviderErrorKind.TIMEOUT, null, ex.getMessage())));
    }

    /**
     * Verifies a webhook on raw bytes before parsing. Paystack signs the raw body with
     * HMAC-SHA512 using the secret key; signature is in x-paystack-signature (hex).
     */
    @Override
    public CompletableFuture<WebhookVerification> verifyWebhook(byte[] rawBody, Map<String, String> headers) {
        String signature = headers.get("x-paystack-signature");
        if (signature == null)
            return CompletableFuture.completedFuture(WebhookVerification.fail(new ProviderError(
                    ProviderErrorKind.AUTHENTICATION, "missing_signature", "x-paystack-signature header missing.")));

        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(options.secretKey().getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            String computed = HexFormat.of().formatHex(mac.doFinal(rawBody));

            // Constant-time comparison.
            byte[] computedBytes = computed.getBytes(StandardCharsets.US_ASCII);
            byte[] providedBytes = signature.toLowerCase().getBytes(StandardCharsets.US_ASCII);
            if (computedBytes.length != providedBytes.length
                    || !java.security.MessageDigest.isEqual(computedBytes, providedBytes))
                return CompletableFuture.completedFuture(WebhookVerification.fail(new ProviderError(
                        ProviderErrorKind.AUTHENTICATION, "invalid_signature", "Webhook signature mismatch.")));

            // Signature valid: now safe to parse event type.
            String eventType = null;
            try {
                JsonNode root = MAPPER.readTree(rawBody);
                if (root.path("event").isTextual()) eventType = root.path("event").asText();
            } catch (Exception ignored) {
                // Valid signature but unparseable body: still verified, event type unknown.
            }
            return CompletableFuture.completedFuture(WebhookVerification.ok(eventType));
        } catch (Exception e) {
            return CompletableFuture.completedFuture(WebhookVerification.fail(new ProviderError(
                    ProviderErrorKind.AUTHENTICATION, null, e.getMessage())));
        }
    }

    private String resolvePayerEmail(String payerRef) {
        if (payerRef != null && payerRef.contains("@")) return payerRef;
        return options.payerEmailFallback();
    }

    private static boolean isValidReference(String reference) {
        if (reference == null || reference.isEmpty() || reference.length() > 100) return false;
        for (char c : reference.toCharArray()) {
            if (!(Character.isLetterOrDigit(c) || c == '-' || c == '.' || c == '=')) return false;
        }
        return true;
    }

    private static ProviderError mapHttpError(int statusCode, String body) {
        String providerCode = null;
        String message = "HTTP " + statusCode;
        try {
            JsonNode root = MAPPER.readTree(body);
            if (root.path("message").isTextual()) message = root.path("message").asText();
            if (root.path("code").isTextual()) providerCode = root.path("code").asText();
        } catch (Exception ignored) { /* keep default message */ }

        // Paystack returns HTTP 400 with code "transaction_not_found" for unknown references.
        if (providerCode != null && providerCode.toLowerCase().contains("not_found"))
            return new ProviderError(ProviderErrorKind.NOT_FOUND, providerCode, message);

        return switch (statusCode) {
            case 401, 403 -> new ProviderError(ProviderErrorKind.AUTHENTICATION, providerCode, message);
            case 429 -> new ProviderError(ProviderErrorKind.RATE_LIMITED, providerCode, message);
            case 400 -> new ProviderError(ProviderErrorKind.INVALID_REQUEST, providerCode, message);
            case 404 -> new ProviderError(ProviderErrorKind.NOT_FOUND, providerCode, message);
            default -> statusCode >= 500
                    ? new ProviderError(ProviderErrorKind.PROVIDER_UNAVAILABLE, providerCode, message)
                    : ProviderError.fromProviderCode(providerCode, message);
        };
    }
}
