using System.Collections.Frozen;
using System.Reflection;

namespace PayVouch.Core.Lifecycle;

public enum LifecycleDimension { Execution, Amount, Settlement, Dispute }

public sealed record TransitionRule(string From, string Event, string To);

/// <summary>
/// Transition tables generated from specification/lifecycle-*.csv (embedded).
/// No hand-edited transitions: the tables are the only source of legal moves.
/// </summary>
public static class LifecycleTables
{
    private static readonly FrozenDictionary<LifecycleDimension, FrozenDictionary<(string From, string Event), string>> Transitions;
    private static readonly FrozenDictionary<LifecycleDimension, FrozenSet<string>> States;

    static LifecycleTables()
    {
        var all = new Dictionary<LifecycleDimension, List<TransitionRule>>();
        foreach (var dim in Enum.GetValues<LifecycleDimension>())
            all[dim] = Load(dim);

        var map = new Dictionary<LifecycleDimension, FrozenDictionary<(string, string), string>>();
        var states = new Dictionary<LifecycleDimension, FrozenSet<string>>();
        foreach (var (dim, rules) in all)
        {
            map[dim] = rules.ToFrozenDictionary(r => (r.From, r.Event), r => r.To);
            states[dim] = rules.SelectMany(r => new[] { r.From, r.To }).ToFrozenSet(StringComparer.Ordinal);
        }
        Transitions = map.ToFrozenDictionary();
        States = states.ToFrozenDictionary();
    }

    private static List<TransitionRule> Load(LifecycleDimension dimension)
    {
        var file = dimension switch
        {
            LifecycleDimension.Execution => "lifecycle-execution.csv",
            LifecycleDimension.Amount => "lifecycle-amount.csv",
            LifecycleDimension.Settlement => "lifecycle-settlement.csv",
            LifecycleDimension.Dispute => "lifecycle-dispute.csv",
            _ => throw new ArgumentOutOfRangeException(nameof(dimension)),
        };
        var assembly = typeof(LifecycleTables).Assembly;
        using var stream = assembly.GetManifestResourceStream($"PayVouch.Core.{file}")
            ?? throw new InvalidOperationException($"{file} embedded resource missing");
        using var reader = new StreamReader(stream);
        var rules = new List<TransitionRule>();
        var first = true;
        string? line;
        while ((line = reader.ReadLine()) is not null)
        {
            if (first) { first = false; continue; } // header
            if (string.IsNullOrWhiteSpace(line)) continue;
            var parts = line.Split(',', 4);
            rules.Add(new TransitionRule(parts[0].Trim(), parts[1].Trim(), parts[2].Trim()));
        }
        return rules;
    }

    /// <summary>Returns the target state for a legal transition, or null if illegal.</summary>
    public static string? TryTransition(LifecycleDimension dimension, string from, string eventName) =>
        Transitions[dimension].TryGetValue((from, eventName), out var to) ? to : null;

    /// <summary>All legal (from, event, to) triples for exhaustive testing.</summary>
    public static IReadOnlyList<TransitionRule> AllRules(LifecycleDimension dimension) =>
        Transitions[dimension].Select(kv => new TransitionRule(kv.Key.From, kv.Key.Event, kv.Value)).ToList();

    /// <summary>All known states for a dimension (from and to values in the table).</summary>
    public static IReadOnlySet<string> KnownStates(LifecycleDimension dimension) => States[dimension];

    /// <summary>Throws unless the transition is legal.</summary>
    public static string RequireTransition(LifecycleDimension dimension, string from, string eventName)
    {
        var to = TryTransition(dimension, from, eventName);
        if (to is null)
            throw new InvalidOperationException($"Illegal {dimension} transition: {from} --{eventName}-->");
        return to;
    }
}
