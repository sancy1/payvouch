package dev.payvouch.storage.postgres;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.payvouch.core.audit.ShadowAuditor;
import dev.payvouch.core.evidence.EvidenceReceipt;
import dev.payvouch.core.evidence.EvidenceReceiptService;
import dev.payvouch.core.evidence.EvidenceRecord;
import dev.payvouch.core.execution.Outcome;
import dev.payvouch.core.execution.OutcomeKind;
import dev.payvouch.core.idempotency.IdempotencyFingerprint;
import dev.payvouch.core.idempotency.IdempotencyMismatchException;
import dev.payvouch.core.intents.PaymentIntent;
import dev.payvouch.core.lifecycle.LifecycleDimension;
import dev.payvouch.core.observability.PaymentTelemetry;
import dev.payvouch.core.operations.Operation;
import dev.payvouch.core.pipeline.ChargeContext;
import dev.payvouch.core.pipeline.ChargePipeline;
import dev.payvouch.core.pipeline.PreflightRejectedException;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.storage.TenantContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Developer facade: safe behaviour is the easy path. One call to charge; no refund, retry
 * or state-setter methods exist. Idempotency key is required.
 */
public final class PayVouchFacade {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final String connectionString;
    private final PostgresIntentStore intents;
    private final IdempotencyStore idempotency;
    private final ExecutionEngine engine;
    private final OperationStore operations;
    private final FacadeConfig config;

    public PayVouchFacade(String connectionString) {
        this(connectionString, FacadeConfig.empty());
    }

    public PayVouchFacade(String connectionString, FacadeConfig config) {
        this.connectionString = connectionString;
        this.intents = new PostgresIntentStore(connectionString);
        this.idempotency = new IdempotencyStore(connectionString);
        this.operations = new OperationStore(connectionString);
        this.engine = new ExecutionEngine(operations);
        this.config = config != null ? config : FacadeConfig.empty();
    }

    /** Creates the intent, reserves the idempotency key and executes once. */
    public CompletableFuture<ChargeResult> charge(TenantContext tenant, String idemKey,
                                                   PaymentIntent intent,
                                                   ProviderAdapter adapter) {
        return charge(tenant, idemKey, intent, adapter, null);
    }

    /**
     * Creates the intent, reserves the idempotency key, runs the configured
     * pre-dispatch pipeline, then executes once. A pipeline refusal transitions the
     * operation to REJECTED (preflight_rejected) — nothing is dispatched.
     */
    public CompletableFuture<ChargeResult> charge(TenantContext tenant, String idemKey,
                                                   PaymentIntent intent,
                                                   ProviderAdapter adapter,
                                                   ChargeContext context) {
        if (!intent.tenantId().equals(tenant.tenantId()))
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "Intent tenant does not match the tenant context."));
        return intents.save(intent)
                .thenCompose(v -> {
                    String fingerprint = IdempotencyFingerprint.forIntent("charge", intent, idemKey);
                    return idempotency.reserve(tenant, idemKey, fingerprint,
                            intent.intentId(), intent.version());
                })
                .thenCompose(reservation -> {
                    if (reservation.kind() == ReservationKind.Mismatch)
                        return CompletableFuture.failedFuture(new IdempotencyMismatchException());
                    if (reservation.kind() == ReservationKind.Replay) {
                        return operations.getOperationState(tenant, reservation.operationId())
                                .thenApply(existing -> new ChargeResult(
                                        reservation.publicRef() != null ? reservation.publicRef().value() : null,
                                        reservation.operationId(),
                                        existing != null ? switch (existing.executionState()) {
                                            case "SUCCEEDED" -> OutcomeKind.SUCCEEDED;
                                            case "REJECTED" -> OutcomeKind.REJECTED;
                                            default -> OutcomeKind.UNKNOWN;
                                        } : OutcomeKind.UNKNOWN,
                                        null));
                    }

                    UUID operationId = reservation.operationId();
                    String publicRef = reservation.publicRef().value();

                    // Pre-dispatch checks. A refusal terminates the operation as REJECTED;
                    // nothing is ever sent to the provider.
                    CompletableFuture<ChargeResult> preflight =
                            (config.pipeline() != null && context != null)
                            ? config.pipeline().evaluate(tenant, intent.amount(), context)
                                    .thenApply(r -> (ChargeResult) null)
                                    .handle((result, ex) -> {
                                        if (ex == null) return CompletableFuture.completedFuture(result);
                                        Throwable cause = ex instanceof java.util.concurrent.CompletionException ce
                                                && ce.getCause() != null ? ce.getCause() : ex;
                                        if (cause instanceof PreflightRejectedException pre) {
                                            return rejectPreflight(tenant, operationId, pre)
                                                    .thenApply(x -> new ChargeResult(publicRef, operationId,
                                                            OutcomeKind.REJECTED, null,
                                                            pre.check() + ": " + pre.reason(), null));
                                        }
                                        return CompletableFuture.<ChargeResult>failedFuture(
                                                cause instanceof RuntimeException re ? re
                                                        : new IllegalStateException(cause));
                                    }).thenCompose(f -> f)
                            : CompletableFuture.completedFuture(null);

                    return preflight.thenCompose(rejected -> {
                        if (rejected != null) return CompletableFuture.completedFuture(rejected);
                        return dispatch(tenant, intent, adapter, publicRef, operationId, context);
                    });
                });
    }

    private CompletableFuture<Void> rejectPreflight(TenantContext tenant, UUID operationId,
                                                    PreflightRejectedException ex) {
        return operations.getOperationState(tenant, operationId)
                .thenCompose(state -> {
                    if (state == null) return CompletableFuture.completedFuture(null);
                    String payload;
                    try {
                        payload = JSON.writeValueAsString(java.util.Map.of(
                                "check", ex.check(), "reason", ex.reason()));
                    } catch (Exception e) {
                        payload = null;
                    }
                    return operations.transition(tenant, operationId, state.rowVersion(),
                            LifecycleDimension.Execution, "CREATED", "preflight_rejected",
                            "preflight_rejected", payload)
                            .thenApply(x -> (Void) null);
                });
    }

    private CompletableFuture<ChargeResult> dispatch(TenantContext tenant, PaymentIntent intent,
                                                     ProviderAdapter adapter, String publicRef,
                                                     UUID operationId, ChargeContext context) {
        InitiateRequest request = new InitiateRequest(
                publicRef, intent.amount(), intent.payerRef(),
                intent.payeeRef(), intent.purpose(), intent.methods(), intent.expiresAt());
        long startNanos = System.nanoTime();
        return engine.execute(tenant, operationId, adapter, request)
                .thenApply(outcome -> {
                    Duration duration = Duration.ofNanos(System.nanoTime() - startNanos);
                    if (context != null && config.pipeline() != null) {
                        config.pipeline().recordOutcome(context, intent.amount(),
                                intent.payeeRef() != null ? intent.payeeRef() : "",
                                outcome.kind(), publicRef, outcome.providerRef(), duration,
                                config.auditor());
                    } else {
                        PaymentTelemetry.recordOperation("charge", outcome.kind().name(),
                                outcome.providerRef(), null, publicRef);
                        PaymentTelemetry.recordDuration(duration.toMillis() / 1000.0, "charge",
                                outcome.providerRef());
                    }
                    String receiptJson = config.evidenceReceiptSecret() != null
                            ? buildReceiptJson(intent, outcome, publicRef)
                            : null;
                    return new ChargeResult(publicRef, operationId, outcome.kind(),
                            outcome.nextAction(), null, receiptJson);
                });
    }

    /** Builds a portable evidence receipt (IN-03) for the completed charge. */
    private String buildReceiptJson(PaymentIntent intent, Outcome outcome, String publicRef) {
        List<EvidenceRecord> records = new ArrayList<>();
        records.add(new EvidenceRecord("intent", intent.intentId().toString(), intent.digest()));
        records.add(new EvidenceRecord("operation", publicRef, outcome.kind().name()));
        if (outcome.providerRef() != null)
            records.add(new EvidenceRecord("provider_ref", publicRef, outcome.providerRef()));
        EvidenceReceipt receipt = EvidenceReceiptService.create(records, config.evidenceReceiptSecret());
        try {
            return JSON.writeValueAsString(receipt);
        } catch (Exception e) {
            return null;
        }
    }

    /** Reads the current status of an operation by public reference. */
    public CompletableFuture<Operation> getStatus(TenantContext tenant, String publicRef) {
        return operations.resolveByPublicRef(tenant, publicRef);
    }

    /** Resolves an UNKNOWN operation via the outcome resolver. */
    public CompletableFuture<String> resolve(TenantContext tenant, UUID operationId,
                                             ProviderAdapter adapter, ProviderProfile profile) {
        OutcomeResolver resolver = new OutcomeResolver(operations, connectionString);
        return resolver.resolve(tenant, operationId, adapter, profile);
    }
}
