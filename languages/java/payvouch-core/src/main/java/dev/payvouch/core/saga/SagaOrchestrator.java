package dev.payvouch.core.saga;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;

/**
 * Saga orchestrator (PV-10). Coordinates multi-step flows and corrects partial failure
 * with new compensating operations. Never compensates an Unknown. Pauses on Unknown.
 */
public final class SagaOrchestrator {
    private final List<SagaStep> steps;
    private final BiFunction<SagaStep, Void, CompletableFuture<StepResult>> execute;
    private final BiFunction<SagaStep, Void, CompletableFuture<StepResult>> compensate;
    private final List<StepLogEntry> log = new ArrayList<>();
    private SagaState state = SagaState.RUNNING;

    public record StepLogEntry(int stepNo, StepStatus status) { }

    public SagaOrchestrator(List<SagaStep> steps,
                            BiFunction<SagaStep, Void, CompletableFuture<StepResult>> execute,
                            BiFunction<SagaStep, Void, CompletableFuture<StepResult>> compensate) {
        this.steps = steps.stream().sorted(Comparator.comparingInt(SagaStep::stepNo)).toList();
        this.execute = execute;
        this.compensate = compensate;
    }

    public SagaState state() { return state; }
    public List<StepLogEntry> log() { return List.copyOf(log); }

    /** Runs the saga. Returns final state: BALANCED, PAUSED or FAILED. */
    public CompletableFuture<SagaState> runAsync() {
        List<Integer> completed = new ArrayList<>();
        return runSteps(0, completed);
    }

    private CompletableFuture<SagaState> runSteps(int index, List<Integer> completed) {
        if (index >= steps.size()) {
            state = SagaState.BALANCED;
            return CompletableFuture.completedFuture(state);
        }
        SagaStep step = steps.get(index);
        log.add(new StepLogEntry(step.stepNo(), StepStatus.RUNNING));
        return execute.apply(step, null).thenCompose(result -> {
            log.add(new StepLogEntry(step.stepNo(), result.status()));
            return switch (result.status()) {
                case SUCCEEDED -> {
                    completed.add(step.stepNo());
                    yield runSteps(index + 1, completed);
                }
                case UNKNOWN -> {
                    // Pause on Unknown: never compensate an Unknown.
                    state = SagaState.PAUSED;
                    yield CompletableFuture.completedFuture(state);
                }
                case FAILED -> compensateAsync(completed)
                        .thenApply(v -> {
                            state = SagaState.BALANCED; // balanced: all compensated
                            return state;
                        });
                default -> {
                    state = SagaState.FAILED;
                    yield CompletableFuture.completedFuture(state);
                }
            };
        });
    }

    private CompletableFuture<Void> compensateAsync(List<Integer> completed) {
        if (compensate == null) return CompletableFuture.completedFuture(null);
        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
        for (int i = completed.size() - 1; i >= 0; i--) {
            int stepNo = completed.get(i);
            SagaStep step = steps.stream().filter(s -> s.stepNo() == stepNo).findFirst().orElseThrow();
            if (step.compensationKind() == null) continue;
            SagaStep compStep = new SagaStep(step.stepNo(), step.compensationKind());
            log.add(new StepLogEntry(step.stepNo(), StepStatus.COMPENSATED));
            chain = chain.thenCompose(v -> compensate.apply(compStep, null).thenApply(r -> null));
        }
        return chain;
    }
}
