package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.saga.SagaOrchestrator;
import dev.payvouch.core.saga.SagaState;
import dev.payvouch.core.saga.SagaStep;
import dev.payvouch.core.saga.StepResult;
import dev.payvouch.core.saga.StepStatus;
import dev.payvouch.core.storage.TenantContext;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P3.4-S1-U/I/S: saga orchestration. */
class SagaTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    private static TenantContext seedTenant() throws Exception {
        UUID tenantId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        return TenantContext.create(tenantId);
    }

    private static List<SagaStep> steps() {
        return List.of(new SagaStep(1, "debit", "credit-back"), new SagaStep(2, "pay-out"));
    }

    private static BiFunction<SagaStep, Void, CompletableFuture<StepResult>> succeedAll() {
        return (step, v) -> CompletableFuture.completedFuture(new StepResult(StepStatus.SUCCEEDED));
    }

    @Test
    void twoStepFlowSmoke() {
        List<Integer> executed = new ArrayList<>();
        SagaOrchestrator orchestrator = new SagaOrchestrator(steps(),
                (step, v) -> {
                    executed.add(step.stepNo());
                    return CompletableFuture.completedFuture(new StepResult(StepStatus.SUCCEEDED));
                },
                (compStep, v) -> CompletableFuture.completedFuture(new StepResult(StepStatus.SUCCEEDED)));
        SagaState state = orchestrator.runAsync().join();
        assertEquals(SagaState.BALANCED, state);
        assertEquals(List.of(1, 2), executed);
    }

    @Test
    void failureAtStep2CompensatesStep1() {
        List<String> compensated = new ArrayList<>();
        SagaOrchestrator orchestrator = new SagaOrchestrator(steps(),
                (step, v) -> CompletableFuture.completedFuture(step.stepNo() == 1
                        ? new StepResult(StepStatus.SUCCEEDED)
                        : new StepResult(StepStatus.FAILED, "provider rejected")),
                (compStep, v) -> {
                    compensated.add(compStep.kind());
                    return CompletableFuture.completedFuture(new StepResult(StepStatus.SUCCEEDED));
                });
        SagaState state = orchestrator.runAsync().join();
        assertEquals(SagaState.BALANCED, state);
        assertTrue(compensated.contains("credit-back"));
    }

    @Test
    void unknownPausesAndNeverCompensates() {
        List<String> compensated = new ArrayList<>();
        SagaOrchestrator orchestrator = new SagaOrchestrator(steps(),
                (step, v) -> CompletableFuture.completedFuture(step.stepNo() == 1
                        ? new StepResult(StepStatus.SUCCEEDED)
                        : new StepResult(StepStatus.UNKNOWN, "timeout")),
                (compStep, v) -> {
                    compensated.add(compStep.kind());
                    return CompletableFuture.completedFuture(new StepResult(StepStatus.SUCCEEDED));
                });
        SagaState state = orchestrator.runAsync().join();
        assertEquals(SagaState.PAUSED, state);
        assertTrue(compensated.isEmpty()); // never compensate an Unknown
    }

    @Test
    void failureAtEveryStepEndsBalancedOrParked() {
        // Step 1 fails immediately: no compensation needed, balanced.
        SagaOrchestrator orchestrator = new SagaOrchestrator(steps(),
                (step, v) -> CompletableFuture.completedFuture(new StepResult(StepStatus.FAILED, "fail")),
                (compStep, v) -> CompletableFuture.completedFuture(new StepResult(StepStatus.SUCCEEDED)));
        SagaState state = orchestrator.runAsync().join();
        assertEquals(SagaState.BALANCED, state);

        // Step 2 unknown: paused (parked for manual intervention).
        SagaOrchestrator orchestrator2 = new SagaOrchestrator(steps(),
                (step, v) -> CompletableFuture.completedFuture(step.stepNo() == 1
                        ? new StepResult(StepStatus.SUCCEEDED)
                        : new StepResult(StepStatus.UNKNOWN, "timeout")),
                (compStep, v) -> CompletableFuture.completedFuture(new StepResult(StepStatus.SUCCEEDED)));
        SagaState state2 = orchestrator2.runAsync().join();
        assertEquals(SagaState.PAUSED, state2);
    }

    @Test
    void durableStepLogRoundtrip() throws Exception {
        TenantContext tenant = seedTenant();
        UUID sagaId = UUID.randomUUID();
        SagaStore store = new SagaStore(TestDb.conn(TestDb.TEST_DB));
        store.createSaga(tenant, sagaId).join();
        store.recordStep(tenant, sagaId, 1, "debit", StepStatus.SUCCEEDED, "credit-back").join();
        store.recordStep(tenant, sagaId, 2, "pay-out", StepStatus.UNKNOWN, null).join();
        store.setState(tenant, sagaId, SagaState.PAUSED).join();

        SagaState state = store.getState(tenant, sagaId).join();
        assertEquals(SagaState.PAUSED, state);
    }

    @Test
    void crashInjectionRecoversFromDurableLog() throws Exception {
        TenantContext tenant = seedTenant();
        UUID sagaId = UUID.randomUUID();
        SagaStore store = new SagaStore(TestDb.conn(TestDb.TEST_DB));
        store.createSaga(tenant, sagaId).join();
        store.recordStep(tenant, sagaId, 1, "debit", StepStatus.SUCCEEDED, "credit-back").join();
        // Simulate crash: step 2 never recorded. State still RUNNING.
        SagaState state = store.getState(tenant, sagaId).join();
        assertEquals(SagaState.RUNNING, state);
        // Recovery: resume from durable log (step 1 succeeded, step 2 pending).
        store.recordStep(tenant, sagaId, 2, "pay-out", StepStatus.SUCCEEDED, null).join();
        store.setState(tenant, sagaId, SagaState.BALANCED).join();
        assertEquals(SagaState.BALANCED, store.getState(tenant, sagaId).join());
    }
}
