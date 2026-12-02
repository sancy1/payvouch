using PayVouch.Testing;
using PayVouch.Testing.Scenarios;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.2-S1-U/I/S: scenario runner, fake provider, failure laboratory.</summary>
public class ScenarioTests
{
    private static string ScenariosDir()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "conformance"))) dir = dir.Parent;
        return Path.Combine(dir!.FullName, "conformance", "scenarios");
    }

    [Fact]
    public void Loader_parses_all_kit_scenarios()
    {
        var scenarios = ScenarioLoader.LoadDirectory(ScenariosDir());
        Assert.Equal(16, scenarios.Count);
        Assert.All(scenarios, s => Assert.Matches(@"^C-\d{3}$", s.Id));
    }

    [Fact]
    public void Loader_rejects_bad_scenarios()
    {
        Assert.Throws<ScenarioFormatException>(() => ScenarioLoader.Load("id: X-1\nphase: 1\ntitle: t\nfeatures: [PV-01]\ngiven: ['provider: accept']\nwhen: ['x']\nexpect: {a: 1}\nfrom_reference_demo: true\n"));
        Assert.Throws<ScenarioFormatException>(() => ScenarioLoader.Load("id: C-099\nphase: 9\ntitle: t\nfeatures: [PV-01]\ngiven: ['provider: accept']\nwhen: ['x']\nexpect: {a: 1}\nfrom_reference_demo: true\n"));
        Assert.Throws<ScenarioFormatException>(() => ScenarioLoader.Load("id: C-099\nphase: 1\ntitle: t\nfeatures: []\ngiven: ['provider: accept']\nwhen: ['x']\nexpect: {a: 1}\nfrom_reference_demo: true\n"));
    }

    [Fact]
    public async Task FakeProvider_honours_scripts()
    {
        var provider = new FakeProvider();
        provider.Script("r1", FakeBehaviour.Reject);
        provider.Script("r2", FakeBehaviour.LoseResponse);
        provider.Script("r3", FakeBehaviour.NotFound);

        Assert.Equal(FakeOutcomeKind.Rejected, (await provider.CallAsync("r1", "p")).Kind);
        await Assert.ThrowsAsync<TimeoutException>(() => provider.CallAsync("r2", "p"));
        Assert.Equal(FakeOutcomeKind.NotFound, (await provider.CallAsync("r3", "p")).Kind);
        Assert.Equal(FakeOutcomeKind.Accepted, (await provider.CallAsync("r4", "p")).Kind); // default
        Assert.Equal(4, provider.CallCount);
        Assert.Equal(FakeOutcomeKind.Accepted, provider.Query("r4").Kind);
    }

    [Fact]
    public async Task Phase1_scenarios_pass_with_real_engine()
    {
        var scenarios = ScenarioLoader.LoadDirectory(ScenariosDir());
        var phase1 = scenarios.Where(s => s.Phase == 1 && s.Id is "C-001" or "C-002" or "C-003" or "C-004" or "C-005").ToList();
        Assert.Equal(5, phase1.Count);
        foreach (var scenario in phase1)
        {
            var report = await ScenarioRunner.RunAsync(scenario, new ScenarioEngine());
            Assert.True(report.Passed, $"{scenario.Id} failures: {string.Join("; ", report.Failures)}");
        }
    }

    [Fact]
    public async Task All_scenarios_pass_with_real_engine()
    {
        var scenarios = ScenarioLoader.LoadDirectory(ScenariosDir());
        Assert.Equal(16, scenarios.Count);
        foreach (var scenario in scenarios)
        {
            var report = await ScenarioRunner.RunAsync(scenario, new ScenarioEngine());
            Assert.True(report.Passed, $"{scenario.Id} failures: {string.Join("; ", report.Failures)}");
        }
    }

    [Fact]
    public void C006_is_marked_phase_2()
    {
        var c006 = ScenarioLoader.Load(File.ReadAllText(Path.Combine(ScenariosDir(), "C-006.yaml")));
        Assert.Equal(2, c006.Phase);
    }

    private sealed class StubEngine : IScenarioEngine
    {
        public Task<ScenarioRunResult> ExecuteAsync(Scenario scenario, ScenarioContext context, CancellationToken cancellationToken = default)
        {
            var result = new ScenarioRunResult();
            foreach (var (key, value) in scenario.Expect)
                result.Metrics[key] = value;
            return Task.FromResult(result);
        }
    }

    [Fact]
    public async Task Smoke_one_scenario_end_to_end_against_a_stub()
    {
        var c001 = ScenarioLoader.Load(File.ReadAllText(Path.Combine(ScenariosDir(), "C-001.yaml")));
        var report = await ScenarioRunner.RunAsync(c001, new StubEngine());
        Assert.True(report.Passed, string.Join("; ", report.Failures));
    }

    [Fact]
    public void Core_does_not_reference_the_testing_assembly()
    {
        var core = typeof(PayVouch.Core.Security.SecretString).Assembly;
        Assert.DoesNotContain(core.GetReferencedAssemblies(), a => a.Name == "PayVouch.Testing");
    }
}
