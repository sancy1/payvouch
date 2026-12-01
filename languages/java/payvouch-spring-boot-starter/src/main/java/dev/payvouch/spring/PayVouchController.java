package dev.payvouch.spring;

import dev.payvouch.core.ExecutionState;
import dev.payvouch.core.idempotency.IdempotencyMismatchException;
import dev.payvouch.core.idempotency.MissingIdempotencyKeyException;
import dev.payvouch.core.intents.PaymentIntent;
import dev.payvouch.core.money.Money;
import dev.payvouch.core.operations.Operation;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.storage.TenantContext;
import dev.payvouch.core.webhooks.WebhookSignatureVerifier;
import dev.payvouch.provider.privy.PrivyWebhookVerifier;
import dev.payvouch.storage.postgres.ChargeResult;
import dev.payvouch.storage.postgres.PayVouchFacade;
import dev.payvouch.storage.postgres.WebhookInbox;
import dev.payvouch.storage.postgres.WebhookReceipt;
import dev.payvouch.storage.postgres.WebhookReceiptKind;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** PayVouch endpoints: charge, status, webhook. */
@RestController
@RequestMapping("/payvouch")
public class PayVouchController {

    private final PayVouchOptions options;
    private final PayVouchFacade facade;
    private final WebhookInbox inbox;
    private final ProviderAdapter adapter;
    private final WebhookSignatureVerifier webhookVerifier;

    public PayVouchController(PayVouchOptions options, PayVouchFacade facade,
                              WebhookInbox inbox, ProviderAdapter adapter,
                              WebhookSignatureVerifier webhookVerifier) {
        this.options = options;
        this.facade = facade;
        this.inbox = inbox;
        this.adapter = adapter;
        this.webhookVerifier = webhookVerifier;
    }

    @PostMapping(value = "/charge", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CompletableFuture<ResponseEntity<?>> charge(@RequestBody ChargeRequest body,
                                                       @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(
                (ResponseEntity<?>) ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
        if (body == null) return CompletableFuture.completedFuture((ResponseEntity<?>) ResponseEntity.badRequest()
                .body(Map.of("error", "invalid_request")));
        if (body.methods() == null || body.methods().isEmpty()
                || body.payerRef() == null || body.payerRef().isBlank()
                || body.payeeRef() == null || body.payeeRef().isBlank()
                || body.purpose() == null || body.purpose().isBlank())
            return CompletableFuture.completedFuture((ResponseEntity<?>) ResponseEntity.badRequest()
                    .body(Map.of("error", "invalid_request")));
        try {
            PaymentIntent intent = PaymentIntent.create(
                    options.tenantId(), Money.of(body.amountMinor(), body.currency()),
                    body.payerRef(), body.payeeRef(), body.purpose(), body.methods(),
                    null, null, Map.of());
            TenantContext tenant = TenantContext.create(options.tenantId());
            return facade.charge(tenant, body.idemKey(), intent, adapter)
                    .<ResponseEntity<?>>thenApply(result -> {
                        Map<String, Object> payload = new HashMap<>();
                        payload.put("publicRef", result.publicRef());
                        payload.put("outcome", result.outcome().name());
                        payload.put("nextAction", result.nextAction());
                        return (ResponseEntity<?>) ResponseEntity.ok(payload);
                    })
                    .exceptionally(ex -> chargeError(unwrap(ex)));
        } catch (RuntimeException e) {
            return CompletableFuture.completedFuture(chargeError(e));
        }
    }

    @GetMapping("/operations/{publicRef}")
    public CompletableFuture<ResponseEntity<?>> getStatus(@PathVariable String publicRef,
                                                          @RequestHeader HttpHeaders headers) {
        if (!isAuthorized(headers)) return CompletableFuture.completedFuture(
                (ResponseEntity<?>) ResponseEntity.status(HttpStatus.UNAUTHORIZED).build());
        TenantContext tenant = TenantContext.create(options.tenantId());
        return facade.getStatus(tenant, publicRef)
                .thenApply(op -> {
                    if (op == null) return (ResponseEntity<?>) ResponseEntity.notFound().build();
                    Map<String, Object> payload = new HashMap<>();
                    payload.put("publicRef", op.publicRef().value());
                    payload.put("state", op.state().name());
                    return (ResponseEntity<?>) ResponseEntity.ok(payload);
                });
    }

    @PostMapping(value = "/webhooks/{providerId}", consumes = MediaType.ALL_VALUE)
    public CompletableFuture<ResponseEntity<?>> webhook(@PathVariable String providerId,
                                                        @RequestBody byte[] rawBody,
                                                        @RequestHeader HttpHeaders headers) {
        // Only the configured provider's webhooks are accepted.
        ProviderProfile profile = options.profile();
        if (profile != null
                && !providerId.equalsIgnoreCase(profile.provider()))
            return CompletableFuture.completedFuture(
                    (ResponseEntity<?>) ResponseEntity.notFound().build());

        Map<String, String> headerMap = new HashMap<>();
        // Normalize to lowercase: verifiers look up lowercase header names.
        headers.forEach((k, v) -> headerMap.put(k.toLowerCase(java.util.Locale.ROOT),
                v.isEmpty() ? "" : v.get(0)));

        TenantContext tenant = TenantContext.create(options.tenantId());
        return inbox.receive(tenant, providerId, rawBody, headerMap, webhookVerifier)
                .thenCompose(receipt -> {
                    if (receipt.kind() == WebhookReceiptKind.Rejected)
                        return CompletableFuture.completedFuture((ResponseEntity<?>) ResponseEntity.badRequest()
                                .body(Map.of("error", receipt.reason() != null ? receipt.reason() : "rejected")));
                    if (receipt.kind() == WebhookReceiptKind.Stored
                            && profile != null && receipt.eventId() != null) {
                        return inbox.process(tenant, providerId, receipt.eventId(), adapter, profile)
                                .thenApply(x -> (ResponseEntity<?>) ResponseEntity.ok(Map.of("kind", receipt.kind().name())));
                    }
                    return CompletableFuture.completedFuture(
                            (ResponseEntity<?>) ResponseEntity.ok(Map.of("kind", receipt.kind().name())));
                });
    }

    /**
     * PV-51: Privy custody webhooks (Svix-signed). Verifies signature on raw bytes,
     * returns 200 on valid, 400 on invalid. Event→operation correlation is future work.
     */
    @PostMapping(value = "/webhooks/privy", consumes = MediaType.ALL_VALUE)
    public ResponseEntity<?> privyWebhook(@RequestBody byte[] rawBody,
                                          @RequestHeader HttpHeaders headers) {
        String secret = System.getenv("PRIVY_WEBHOOK_SIGNING_SECRET");
        if (secret == null || secret.isEmpty())
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of("error", "PRIVY_WEBHOOK_SIGNING_SECRET not configured"));

        // Cap body size before processing (same limit as WebhookInbox).
        long contentLength = headers.getContentLength();
        if (contentLength > WebhookInbox.MAX_BODY_BYTES)
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();
        if (rawBody.length > WebhookInbox.MAX_BODY_BYTES)
            return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).build();

        String svixId = firstHeader(headers, "svix-id");
        String svixTs = firstHeader(headers, "svix-timestamp");
        String svixSig = firstHeader(headers, "svix-signature");

        if (!PrivyWebhookVerifier.verify(rawBody, svixId, svixTs, svixSig, secret))
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_signature"));

        // Signature valid — acknowledge. Event processing (transaction.confirmed etc.)
        // will be wired to custody operation resolution in a later sprint.
        return ResponseEntity.ok(Map.of("received", true));
    }

    /** Constant-time API key check. No key configured = open (host must protect endpoints). */
    private boolean isAuthorized(HttpHeaders headers) {
        String apiKey = options.apiKey();
        if (apiKey == null) return true;
        String provided = headers.getFirst("X-PayVouch-Key");
        if (provided == null) return false;
        byte[] expected = apiKey.getBytes(StandardCharsets.UTF_8);
        byte[] actual = provided.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, actual);
    }

    private static String firstHeader(HttpHeaders headers, String name) {
        java.util.List<String> values = headers.get(name);
        return values == null || values.isEmpty() ? null : values.get(0);
    }

    private static Throwable unwrap(Throwable ex) {
        return ex instanceof java.util.concurrent.CompletionException
                && ex.getCause() != null ? ex.getCause() : ex;
    }

    private static ResponseEntity<?> chargeError(Throwable cause) {
        if (cause instanceof MissingIdempotencyKeyException)
            return ResponseEntity.badRequest().body(Map.of("error", "missing_idempotency_key"));
        if (cause instanceof IllegalArgumentException)
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_amount"));
        if (cause instanceof IdempotencyMismatchException)
            return ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(Map.of("error", "idempotency_mismatch"));
        if (cause instanceof IllegalStateException && cause.getMessage() != null
                && cause.getMessage().contains("422"))
            return ResponseEntity.unprocessableEntity().body(Map.of("error", "idempotency_mismatch"));
        throw cause instanceof RuntimeException re ? re : new IllegalStateException(cause);
    }
}
