package dev.payvouch.core.saga;

/** A saga step with optional compensation. */
public record SagaStep(int stepNo, String kind, String compensationKind) {

    public SagaStep(int stepNo, String kind) {
        this(stepNo, kind, null);
    }
}
