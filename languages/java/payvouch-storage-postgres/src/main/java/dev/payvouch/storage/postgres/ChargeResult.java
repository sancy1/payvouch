package dev.payvouch.storage.postgres;

import dev.payvouch.core.execution.OutcomeKind;
import dev.payvouch.core.providers.NextAction;

/** Result of a charge call. */
public record ChargeResult(String publicRef, java.util.UUID operationId, OutcomeKind outcome,
                           NextAction nextAction) { }
