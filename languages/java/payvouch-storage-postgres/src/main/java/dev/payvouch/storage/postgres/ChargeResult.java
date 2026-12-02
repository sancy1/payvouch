package dev.payvouch.storage.postgres;

import dev.payvouch.core.execution.OutcomeKind;
import dev.payvouch.core.providers.NextAction;

/**
 * Result of a charge. {@code rejectionReason} is set when a pre-dispatch check
 * refused the payment (outcome is then {@link OutcomeKind#REJECTED}).
 * {@code evidenceReceiptJson} carries a portable evidence receipt (IN-03)
 * when the facade was configured with a receipt secret.
 */
public record ChargeResult(String publicRef, java.util.UUID operationId, OutcomeKind outcome,
                           NextAction nextAction, String rejectionReason,
                           String evidenceReceiptJson) {

    public ChargeResult(String publicRef, java.util.UUID operationId, OutcomeKind outcome,
                        NextAction nextAction) {
        this(publicRef, operationId, outcome, nextAction, null, null);
    }
}
