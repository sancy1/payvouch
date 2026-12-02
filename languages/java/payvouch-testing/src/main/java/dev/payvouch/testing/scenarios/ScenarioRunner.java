package dev.payvouch.testing.scenarios;

import dev.payvouch.testing.FakeBehaviour;
import dev.payvouch.testing.FakeClock;
import dev.payvouch.testing.FakeProvider;
import dev.payvouch.testing.FakeWebhookInbox;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Runs conformance scenarios against an engine and checks expectations. */
public final class ScenarioRunner {
    private ScenarioRunner() { }

    public static CompletableFuture<ScenarioRunReport> run(Scenario scenario, IScenarioEngine engine) {
        ScenarioRunReport report = new ScenarioRunReport(scenario.id());
        ScenarioContext context = buildContext(scenario, report);
        if (!report.failures.isEmpty()) return CompletableFuture.completedFuture(report);

        return engine.execute(scenario, context)
                .handle((result, ex) -> {
                    if (ex != null) {
                        Throwable cause = ex instanceof CompletionException ce ? ce.getCause() : ex;
                        report.failures.add("engine threw: "
                                + (cause != null ? cause.getClass().getSimpleName() : "?")
                                + ": " + (cause != null ? cause.getMessage() : ex.getMessage()));
                        return report;
                    }
                    for (Map.Entry<String, Object> entry : scenario.expect().entrySet()) {
                        String key = entry.getKey();
                        Object expected = entry.getValue();
                        if (!result.metrics.containsKey(key)) {
                            report.failures.add("missing metric '" + key + "'");
                            continue;
                        }
                        Object actual = result.metrics.get(key);
                        if (!metricEquals(expected, actual))
                            report.failures.add("metric '" + key + "': expected " + expected + ", got " + actual);
                    }
                    report.passed = report.failures.isEmpty();
                    return report;
                });
    }

    private static ScenarioContext buildContext(Scenario scenario, ScenarioRunReport report) {
        FakeProvider provider = new FakeProvider();
        ScenarioContext context = new ScenarioContext(provider, new FakeClock(), new FakeWebhookInbox());
        for (String given : scenario.given()) {
            String[] parts = given.split(":", 2);
            if (parts.length != 2) {
                // No-colon givens (e.g. "empty ledger") are engine-handled.
                continue;
            }
            String key = parts[0].trim();
            String value = parts[1].trim();
            switch (key) {
                case "provider" -> {
                    FakeBehaviour behaviour = switch (value) {
                        case "accept" -> FakeBehaviour.Accept;
                        case "reject" -> FakeBehaviour.Reject;
                        case "delay" -> FakeBehaviour.Delay;
                        case "lose_response" -> FakeBehaviour.LoseResponse;
                        case "accept_then_lose_response" -> FakeBehaviour.AcceptThenLoseResponse;
                        case "not_found" -> FakeBehaviour.NotFound;
                        default -> throw new ScenarioFormatException(
                                scenario.id() + ": unknown provider behaviour '" + value + "'");
                    };
                    provider.setDefaultBehaviour(behaviour);
                }
                case "query" -> context.expectedQueryOutcome = value;
                case "state" -> context.initialState = value;
                case "operation" -> context.initialOperationState = value;
                // Engine-handled givens (no runner action needed):
                case "captured", "hold", "budget", "fuse total", "profile",
                     "application handler", "empty ledger" -> { }
                default -> report.failures.add("unsupported given '" + key + "'");
            }
        }
        return context;
    }

    private static boolean metricEquals(Object expected, Object actual) {
        if (expected == null || actual == null) return expected == null && actual == null;
        if (expected instanceof Integer ei && actual instanceof Integer ai) return ei.equals(ai);
        if (expected instanceof Long el && actual instanceof Long al) return el.equals(al);
        if (expected instanceof String es && actual instanceof String as) return es.equals(as);
        return String.valueOf(expected).equals(String.valueOf(actual));
    }
}
