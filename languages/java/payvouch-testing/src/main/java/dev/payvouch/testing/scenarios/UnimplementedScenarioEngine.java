package dev.payvouch.testing.scenarios;

import java.util.concurrent.CompletableFuture;

/** Engine placeholder: every scenario fails with this reason until the real engine exists. */
public final class UnimplementedScenarioEngine implements IScenarioEngine {
    @Override
    public CompletableFuture<ScenarioRunResult> execute(Scenario scenario, ScenarioContext context) {
        return CompletableFuture.failedFuture(new UnsupportedOperationException(
                "engine not implemented (Phase 1 engine arrives in P1.3+)"));
    }
}
