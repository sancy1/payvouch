namespace PayVouch.Testing.Scenarios;

/// <summary>Everything a scenario run needs: the fake provider, clock, webhooks and initial state.</summary>
public sealed class ScenarioContext
{
    public required FakeProvider Provider { get; init; }
    public required FakeClock Clock { get; init; }
    public required FakeWebhookInbox Webhooks { get; init; }
    public string? InitialState { get; set; }
    public string? InitialOperationState { get; set; }
    public string? ExpectedQueryOutcome { get; set; }
}

/// <summary>What the engine produced during a scenario run.</summary>
public sealed class ScenarioRunResult
{
    public Dictionary<string, object?> Metrics { get; } = new(StringComparer.Ordinal);
}

/// <summary>The engine under test. The real engine arrives in P1.3+; tests use fakes or the unimplemented engine.</summary>
public interface IScenarioEngine
{
    Task<ScenarioRunResult> ExecuteAsync(Scenario scenario, ScenarioContext context, CancellationToken cancellationToken = default);
}

/// <summary>Engine placeholder: every scenario fails with this reason until the real engine exists.</summary>
public sealed class UnimplementedScenarioEngine : IScenarioEngine
{
    public Task<ScenarioRunResult> ExecuteAsync(Scenario scenario, ScenarioContext context, CancellationToken cancellationToken = default) =>
        throw new NotImplementedException("engine not implemented (Phase 1 engine arrives in P1.3+)");
}

public sealed class ScenarioRunReport
{
    public required string ScenarioId { get; init; }
    public bool Passed { get; set; }
    public List<string> Failures { get; } = [];
}

/// <summary>Runs conformance scenarios against an engine and checks expectations.</summary>
public static class ScenarioRunner
{
    public static async Task<ScenarioRunReport> RunAsync(Scenario scenario, IScenarioEngine engine, CancellationToken cancellationToken = default)
    {
        var report = new ScenarioRunReport { ScenarioId = scenario.Id };
        var context = BuildContext(scenario, report);
        if (report.Failures.Count > 0) return report;

        ScenarioRunResult result;
        try
        {
            result = await engine.ExecuteAsync(scenario, context, cancellationToken).ConfigureAwait(false);
        }
        catch (Exception ex)
        {
            report.Failures.Add($"engine threw: {ex.GetType().Name}: {ex.Message}");
            return report;
        }

        foreach (var (key, expected) in scenario.Expect)
        {
            if (!result.Metrics.TryGetValue(key, out var actual))
            {
                report.Failures.Add($"missing metric '{key}'");
                continue;
            }
            if (!MetricEquals(expected, actual))
                report.Failures.Add($"metric '{key}': expected {expected}, got {actual}");
        }
        report.Passed = report.Failures.Count == 0;
        return report;
    }

    private static ScenarioContext BuildContext(Scenario scenario, ScenarioRunReport report)
    {
        var provider = new FakeProvider();
        var context = new ScenarioContext { Provider = provider, Clock = new FakeClock(), Webhooks = new FakeWebhookInbox() };
        foreach (var given in scenario.Given)
        {
            var parts = given.Split(':', 2);
            if (parts.Length != 2)
            {
                // No-colon givens (e.g. "empty ledger") are engine-handled.
                continue;
            }
            var key = parts[0].Trim();
            var value = parts[1].Trim();
            switch (key)
            {
                case "provider":
                    provider.DefaultBehaviour = value switch
                    {
                        "accept" => FakeBehaviour.Accept,
                        "reject" => FakeBehaviour.Reject,
                        "delay" => FakeBehaviour.Delay,
                        "lose_response" => FakeBehaviour.LoseResponse,
                        "accept_then_lose_response" => FakeBehaviour.AcceptThenLoseResponse,
                        "not_found" => FakeBehaviour.NotFound,
                        _ => throw new ScenarioFormatException($"{scenario.Id}: unknown provider behaviour '{value}'"),
                    };
                    break;
                case "query":
                    context.ExpectedQueryOutcome = value;
                    break;
                case "state":
                    context.InitialState = value;
                    break;
                case "operation":
                    context.InitialOperationState = value;
                    break;
                // Engine-handled givens (no runner action needed):
                case "captured":
                case "hold":
                case "budget":
                case "fuse total":
                case "profile":
                case "application handler":
                case "empty ledger":
                    break;
                default:
                    report.Failures.Add($"unsupported given '{key}'");
                    break;
            }
        }
        return context;
    }

    private static bool MetricEquals(object? expected, object? actual)
    {
        if (expected is null || actual is null) return expected is null && actual is null;
        if (expected is int ei && actual is int ai) return ei == ai;
        if (expected is long el && actual is long al) return el == al;
        if (expected is string es && actual is string @as) return es == @as;
        return string.Equals(expected.ToString(), actual.ToString(), StringComparison.Ordinal);
    }
}
