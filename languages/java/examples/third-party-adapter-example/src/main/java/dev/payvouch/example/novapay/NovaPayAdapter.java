package dev.payvouch.example.novapay;

import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.InitiateResult;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderCapabilities;
import dev.payvouch.core.providers.ProviderError;
import dev.payvouch.core.providers.ProviderErrorKind;
import dev.payvouch.core.providers.StatusResult;
import dev.payvouch.core.providers.WebhookVerification;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Reference third-party adapter for the fictional "NovaPay" gateway.
 * Demonstrates the PayVouch extensibility contract: a new provider is added
 * entirely in its own package — PayVouch core is never modified.
 *
 * This is a SIMULATED adapter: it models NovaPay's API surface (charge, status,
 * HMAC webhook) without any network calls, so the conformance suite can run
 * without credentials. A real adapter replaces the simulated transport with
 * HttpClient calls to the provider's API.
 */
public final class NovaPayAdapter implements ProviderAdapter {
    private final byte[] webhookSecret;

    /**
     * @param webhookSecret merchant-supplied NovaPay webhook signing secret
     */
    public NovaPayAdapter(String webhookSecret) {
        if (webhookSecret == null || webhookSecret.isEmpty())
            throw new IllegalArgumentException("Webhook secret required.");
        this.webhookSecret = webhookSecret.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public String providerId() {
        return "novapay";
    }

    // NovaPay supports charge + status + webhooks only. No capture/refund/void —
    // the default interface methods fail before any call.
    @Override
    public ProviderCapabilities capabilities() {
        return new ProviderCapabilities(true, true, true);
    }

    @Override
    public CompletableFuture<InitiateResult> initiate(InitiateRequest request) {
        // Simulated: a real adapter POSTs to NovaPay /v1/charges with the merchant's
        // secret key (injected via constructor/options, never stored by PayVouch).
        // On timeout/lost response it MUST return fail(TIMEOUT/UNKNOWN)
        // — never retry, never guess.
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] hash = sha.digest(request.providerRequestRef().getBytes(StandardCharsets.UTF_8));
            String providerRef = "np_" + HexFormat.of().formatHex(hash).substring(0, 16);
            return CompletableFuture.completedFuture(InitiateResult.ok(providerRef));
        } catch (Exception e) {
            return CompletableFuture.completedFuture(InitiateResult.fail(
                    new ProviderError(ProviderErrorKind.UNKNOWN, null, e.getMessage())));
        }
    }

    @Override
    public CompletableFuture<StatusResult> queryStatus(String providerRequestRef) {
        // Simulated status lookup. A real adapter GETs /v1/charges/{ref}.
        // "not_found" is only returned when the provider profile says it is conclusive.
        return CompletableFuture.completedFuture(
                new StatusResult("accepted", providerRequestRef, null));
    }

    @Override
    public CompletableFuture<WebhookVerification> verifyWebhook(byte[] rawBody, Map<String, String> headers) {
        // HMAC-SHA256 over raw bytes, constant-time compare — same rule as every adapter.
        String signature = headers.get("x-novapay-signature");
        if (signature == null || signature.isEmpty())
            return CompletableFuture.completedFuture(WebhookVerification.fail(
                    new ProviderError(ProviderErrorKind.AUTHENTICATION, "missing_signature",
                            "No signature header.")));

        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(webhookSecret, "HmacSHA256"));
            String computed = HexFormat.of().formatHex(mac.doFinal(rawBody));

            byte[] computedBytes = computed.getBytes(StandardCharsets.US_ASCII);
            byte[] providedBytes = signature.toLowerCase(java.util.Locale.ROOT)
                    .getBytes(StandardCharsets.US_ASCII);

            boolean valid = computedBytes.length == providedBytes.length
                    && MessageDigest.isEqual(computedBytes, providedBytes);

            return CompletableFuture.completedFuture(valid
                    ? WebhookVerification.ok("charge.completed")
                    : WebhookVerification.fail(
                            new ProviderError(ProviderErrorKind.AUTHENTICATION, "bad_signature",
                                    "Signature mismatch.")));
        } catch (Exception e) {
            return CompletableFuture.completedFuture(WebhookVerification.fail(
                    new ProviderError(ProviderErrorKind.AUTHENTICATION, null, e.getMessage())));
        }
    }
}
