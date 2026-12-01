package dev.payvouch.storage.postgres;

import dev.payvouch.core.execution.OutcomeKind;
import dev.payvouch.core.idempotency.IdempotencyFingerprint;
import dev.payvouch.core.idempotency.IdempotencyMismatchException;
import dev.payvouch.core.intents.PaymentIntent;
import dev.payvouch.core.operations.Operation;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.storage.TenantContext;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Developer facade: safe behaviour is the easy path. One call to charge; no refund, retry
 * or state-setter methods exist. Idempotency key is required.
 */
public final class PayVouchFacade {
    private final String connectionString;
    private final PostgresIntentStore intents;
    private final IdempotencyStore idempotency;
    private final ExecutionEngine engine;
    private final OperationStore operations;

    public PayVouchFacade(String connectionString) {
        this.connectionString = connectionString;
        this.intents = new PostgresIntentStore(connectionString);
        this.idempotency = new IdempotencyStore(connectionString);
        this.operations = new OperationStore(connectionString);
        this.engine = new ExecutionEngine(operations);
    }

    /** Creates the intent, reserves the idempotency key and executes once. */
    public CompletableFuture<ChargeResult> charge(TenantContext tenant, String idemKey,
                                                  PaymentIntent intent,
                                                  ProviderAdapter adapter) {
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

                    InitiateRequest request = new InitiateRequest(
                            reservation.publicRef().value(), intent.amount(), intent.payerRef(),
                            intent.payeeRef(), intent.purpose(), intent.methods(), intent.expiresAt());
                    return engine.execute(tenant, reservation.operationId(), adapter, request)
                            .thenApply(outcome -> new ChargeResult(
                                    reservation.publicRef().value(), reservation.operationId(),
                                    outcome.kind(), outcome.nextAction()));
                });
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
