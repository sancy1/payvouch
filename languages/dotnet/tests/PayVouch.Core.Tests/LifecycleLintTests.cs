using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P0.4-S2-U: state table lint â€” no unreachable or contradictory rows.</summary>
public class LifecycleLintTests
{
    private static string Root()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "specification"))) dir = dir.Parent;
        return dir?.FullName ?? throw new InvalidOperationException("repository root not found");
    }

    private static List<(string From, string Event, string To)> Load(string file) =>
        File.ReadLines(Path.Combine(Root(), "specification", file))
            .Skip(1).Where(l => l.Length > 0)
            .Select(l => l.Split(','))
            .Select(c => (c[0], c[1], c[2]))
            .ToList();

    public static IEnumerable<object[]> Tables() => new[]
    {
        new object[] { "lifecycle-execution.csv" },
        new object[] { "lifecycle-amount.csv" },
        new object[] { "lifecycle-settlement.csv" },
        new object[] { "lifecycle-dispute.csv" },
    };

    [Theory]
    [MemberData(nameof(Tables))]
    public void No_contradictory_rows(string file)
    {
        var rows = Load(file);
        var seen = new HashSet<(string, string)>();
        foreach (var (from, ev, _) in rows)
            Assert.True(seen.Add((from, ev)), $"{file}: duplicate transition {from}+{ev}");
    }

    [Theory]
    [MemberData(nameof(Tables))]
    public void Every_state_is_reachable_from_the_initial_state(string file)
    {
        var rows = Load(file);
        var states = rows.SelectMany(r => new[] { r.From, r.To }).ToHashSet();
        // Tables are written with the initial state first (it may also be a target, e.g. settlement_failed -> NONE).
        var initial = rows[0].From;
        var reached = new HashSet<string> { initial };
        var frontier = new Queue<string>(new[] { initial });
        while (frontier.Count > 0)
        {
            var cur = frontier.Dequeue();
            foreach (var (_, _, to) in rows.Where(r => r.From == cur))
                if (reached.Add(to)) frontier.Enqueue(to);
        }
        Assert.True(states.SetEquals(reached),
            $"{file}: unreachable states: {string.Join(", ", states.Except(reached))}");
    }

    private static readonly string[] EvidenceEvents = { "confirmed_success", "confirmed_rejection", "conclusive_absence" };

    [Theory]
    [MemberData(nameof(Tables))]
    public void No_transition_turns_unknown_into_failure_without_evidence(string file)
    {
        // Execution dimension rule: UNKNOWN may only leave via confirmed_success,
        // confirmed_rejection or conclusive_absence â€” never via a bare failure event.
        if (file != "lifecycle-execution.csv") return;
        var rows = Load(file);
        foreach (var (from, ev, _) in rows.Where(r => r.From == "UNKNOWN"))
            Assert.Contains(ev, EvidenceEvents);
    }
}
