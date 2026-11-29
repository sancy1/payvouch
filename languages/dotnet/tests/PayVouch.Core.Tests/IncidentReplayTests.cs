using PayVouch.Core.Replay;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P5.5-S1-U/I/S: incident-to-test replay.</summary>
public class IncidentReplayTests
{
    [Fact]
    public void Redaction()
    {
        var events = new List<TimelineEvent>
        {
            new(DateTimeOffset.UtcNow, "payment", "account 1234567890123 John Doe"),
        };
        var redacted = IncidentReplay.ExportRedactedTimeline(events);
        Assert.DoesNotContain("1234567890123", redacted[0].Data);
        Assert.DoesNotContain("John Doe", redacted[0].Data);
        Assert.Contains("****", redacted[0].Data);
    }

    [Fact]
    public void Replay()
    {
        var events = new List<TimelineEvent>
        {
            new(DateTimeOffset.UtcNow.AddMinutes(-5), "intent", "created"),
            new(DateTimeOffset.UtcNow.AddMinutes(-2), "webhook", "confirmed"),
            new(DateTimeOffset.UtcNow, "settlement", "settled"),
        };
        var scenario = IncidentReplay.CreateScenario(events, reviewed: true);
        var replayed = IncidentReplay.Replay(scenario);
        Assert.Equal(3, replayed.Count);
        Assert.Equal("intent", replayed[0].Type);
        Assert.Equal("settlement", replayed[2].Type);
    }

    [Fact]
    public void Generate_one_scenario_smoke()
    {
        var events = new List<TimelineEvent>
        {
            new(DateTimeOffset.UtcNow, "payment", "test"),
        };
        var scenario = IncidentReplay.CreateScenario(events);
        Assert.NotNull(scenario.ScenarioId);
        Assert.Single(scenario.Events);
        Assert.False(scenario.Reviewed); // requires review before joining suite
    }

    [Fact]
    public void Synthetic_identities()
    {
        var id1 = IncidentReplay.SyntheticIdentity("user-123");
        var id2 = IncidentReplay.SyntheticIdentity("user-123");
        Assert.Equal(id1, id2); // deterministic
        Assert.StartsWith("synthetic_", id1);
        Assert.NotEqual("user-123", id1);
    }
}
