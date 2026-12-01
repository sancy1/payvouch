package dev.payvouch.testing.scenarios;

import java.util.concurrent.CompletableFuture;

/** The engine under test. The real engine arrives in P1.3+; tests use fakes or the unimplemented engine. */
public interface IScenarioEngine {
    CompletableFuture<ScenarioRunResult> execute(Scenario scenario, ScenarioContext context);
}
