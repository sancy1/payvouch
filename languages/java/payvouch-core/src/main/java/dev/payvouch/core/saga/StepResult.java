package dev.payvouch.core.saga;

/** Result of executing a step. */
public record StepResult(StepStatus status, String detail) {

    public StepResult(StepStatus status) {
        this(status, null);
    }
}
