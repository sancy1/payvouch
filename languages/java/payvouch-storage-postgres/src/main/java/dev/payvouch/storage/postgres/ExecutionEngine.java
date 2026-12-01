package dev.payvouch.storage.postgres;

import dev.payvouch.core.execution.Outcome;
import dev.payvouch.core.execution.OutcomeKind;
import dev.payvouch.core.lifecycle.LifecycleDimension;
import dev.payvouch.core.operations.Attempt;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.core.providers.InitiateResult;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderError;
import dev.payvouch.core.providers.ProviderErrorKind;
import dev.payvouch.core.storage.TenantContext;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Executes one provider call per operation: commits the attempt before dispatch,
 * applies a deadline, and maps every result to Succeeded/Rejected/Unknown.
 * Phase 1: no second attempt of any kind.
 */
public final class ExecutionEngine {
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(10);

    private final OperationStore operations;

    public ExecutionEngine(OperationStore operations) {
        this.operations = operations;
    }

    public CompletableFuture<Outcome> execute(TenantContext tenant, UUID operationId,
                                              ProviderAdapter adapter, InitiateRequest request) {
        return execute(tenant, operationId, adapter, request, null);
    }

    public CompletableFuture<Outcome> execute(TenantContext tenant, UUID operationId,
                                              ProviderAdapter adapter, InitiateRequest request,
                                              Duration timeout) {
        Duration effectiveTimeout = timeout != null ? timeout : DEFAULT_TIMEOUT;
        return operations.getOperationState(tenant, operationId)
                .thenCompose(state -> {
                    if (state == null)
                        return CompletableFuture.failedFuture(
                                new IllegalStateException("Operation not found."));
                    if (!state.executionState().equals("CREATED"))
                        return CompletableFuture.failedFuture(new IllegalStateException(
                                "Operation is " + state.executionState()
                                        + ", not CREATED; no second attempt in Phase 1."));

                    // Fence: CREATED -> IN_FLIGHT is the single dispatch gate (optimistic version).
                    long version = state.rowVersion();
                    return operations.transition(tenant, operationId, version,
                                    LifecycleDimension.Execution, "CREATED", "dispatch",
                                    null, null)
                            .thenCompose(x -> dispatch(tenant, operationId, adapter, request,
                                    effectiveTimeout, version + 1));
                });
    }

    private CompletableFuture<Outcome> dispatch(TenantContext tenant, UUID operationId,
                                                ProviderAdapter adapter, InitiateRequest request,
                                                Duration timeout, long version) {
        // Commit the attempt before dispatch (INV-1), with a database-clock lease.
        int leaseSeconds = CrashRecoverySweeper.leaseSeconds(timeout);
        Attempt attempt = new Attempt(operationId, tenant.tenantId(), 1, adapter.providerId(),
                request.providerRequestRef(), null, "DISPATCHING", version, leaseSeconds);

        return operations.saveAttempt(attempt)
                .thenCompose(v -> callProvider(adapter, request, timeout)
                        .handle((result, ex) -> {
                            if (ex == null) return result;
                            // Any exception after dispatch is Unknown unless non-dispatch is proven.
                            // Phase 1: conservative Unknown.
                            Throwable cause = ex instanceof java.util.concurrent.CompletionException ce
                                    && ce.getCause() != null ? ce.getCause() : ex;
                            ProviderError error = new ProviderError(
                                    ProviderErrorKind.TIMEOUT, null, cause.getMessage());
                            return InitiateResult.fail(error);
                        }))
                .thenCompose(result -> {
                    // A failed initiate with a non-Rejected error kind is the Unknown path;
                    // Rejected is handled inside applyResult.
                    return applyResult(tenant, operationId, result, version);
                });
    }

    private CompletableFuture<InitiateResult> callProvider(ProviderAdapter adapter,
                                                           InitiateRequest request, Duration timeout) {
        CompletableFuture<InitiateResult> call = adapter.initiate(request);
        return call.orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS);
    }

    private CompletableFuture<Outcome> applyResult(TenantContext tenant, UUID operationId,
                                                   InitiateResult result, long version) {
        if (result.accepted()) {
            return operations.updateAttempt(tenant, operationId, 1, "ANSWERED", result.providerRef())
                    .thenCompose(v -> {
                        if (result.nextAction() != null) {
                            // Provider accepted but requires customer action (redirect etc.): the payment is
                            // NOT complete. Lifecycle: IN_FLIGHT --provider_requires_action--> ACTION_REQUIRED.
                            // Final outcome stays open until webhook/status confirms (OutcomeResolver).
                            return operations.transition(tenant, operationId, version,
                                            LifecycleDimension.Execution, "IN_FLIGHT",
                                            "provider_requires_action", null, null)
                                    .thenApply(x -> new Outcome(OutcomeKind.UNKNOWN,
                                            result.providerRef(), null, result.nextAction()));
                        }
                        return operations.transition(tenant, operationId, version,
                                        LifecycleDimension.Execution, "IN_FLIGHT",
                                        "confirmed_success", null, null)
                                .thenApply(x -> Outcome.succeeded(result.providerRef(), result.nextAction()));
                    });
        }

        if (result.error() != null && result.error().kind() == ProviderErrorKind.REJECTED) {
            return operations.updateAttempt(tenant, operationId, 1, "ANSWERED", null)
                    .thenCompose(v -> operations.transition(tenant, operationId, version,
                                    LifecycleDimension.Execution, "IN_FLIGHT",
                                    "confirmed_rejection", null, null)
                            .thenApply(x -> Outcome.rejected(result.error())));
        }

        // NotFound, timeout, unavailable, unknown: never a failure.
        return markUnknown(tenant, operationId, version, result.error());
    }

    private CompletableFuture<Outcome> markUnknown(TenantContext tenant, UUID operationId,
                                                   long version, ProviderError error) {
        ProviderError safeError = error != null ? error : Outcome.unknown().error();
        return operations.updateAttempt(tenant, operationId, 1, "UNKNOWN", null)
                .thenCompose(v -> operations.transition(tenant, operationId, version,
                        LifecycleDimension.Execution, "IN_FLIGHT", "timeout_or_unclear",
                        null, null)
                        .thenApply(x -> Outcome.unknown(safeError)));
    }
}
