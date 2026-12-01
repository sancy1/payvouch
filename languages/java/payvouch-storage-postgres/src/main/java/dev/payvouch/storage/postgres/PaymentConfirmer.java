package dev.payvouch.storage.postgres;

import dev.payvouch.core.money.Money;
import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.providers.ProviderProfile;
import dev.payvouch.core.providers.StatusResult;
import dev.payvouch.core.storage.TenantContext;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Confirms an operation server-side before changing money state. Compares amount, currency
 * and reference on confirmation; any mismatch holds the operation (quarantine).
 */
public final class PaymentConfirmer {
    private final OperationStore operations;
    private final String connectionString;

    public PaymentConfirmer(OperationStore operations, String connectionString) {
        this.operations = operations;
        this.connectionString = connectionString;
    }

    public CompletableFuture<String> confirm(TenantContext tenant, UUID operationId,
                                             ProviderAdapter adapter, ProviderProfile profile,
                                             Money expectedAmount) {
        return operations.getOperationState(tenant, operationId)
                .thenCompose(state -> {
                    if (state == null)
                        return CompletableFuture.failedFuture(
                                new IllegalStateException("Operation not found."));
                    if (!state.executionState().equals("UNKNOWN"))
                        return CompletableFuture.completedFuture(state.executionState());

                    return operations.getLatestAttempt(tenant, operationId)
                            .thenCompose(attempt -> {
                                if (attempt == null)
                                    return CompletableFuture.failedFuture(
                                            new IllegalStateException("No attempt to confirm."));
                                return adapter.queryStatus(attempt.providerRequestRef())
                                        .thenCompose(status -> {
                                            // Compare amount, currency and reference on confirmation.
                                            // Mismatch holds the operation.
                                            boolean mismatch =
                                                    (status.amountMinor() != null
                                                            && status.amountMinor() != expectedAmount.minorUnits())
                                                    || (status.currency() != null
                                                            && !status.currency().equals(expectedAmount.currency().code()))
                                                    || (status.providerRef() != null
                                                            && attempt.providerRef() != null
                                                            && !status.providerRef().equals(attempt.providerRef()));
                                            if (mismatch) {
                                                return operations.quarantine(tenant, operationId,
                                                                state.rowVersion(),
                                                                "confirmation mismatch: amount/currency/reference")
                                                        .thenApply(x -> "QUARANTINED");
                                            }
                                            OutcomeResolver resolver = new OutcomeResolver(operations, connectionString);
                                            return resolver.resolve(tenant, operationId, adapter, profile);
                                        });
                            });
                });
    }
}
