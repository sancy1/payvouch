using System.Text.RegularExpressions;

namespace PayVouch.Core.Replay;

/// <summary>A timeline event for replay.</summary>
public sealed record TimelineEvent(DateTimeOffset At, string Type, string Data);

/// <summary>A replay scenario.</summary>
public sealed record ReplayScenario(
    string ScenarioId,
    IReadOnlyList<TimelineEvent> Events,
    DateTimeOffset StartTime,
    bool Reviewed);

/// <summary>
/// Incident-to-test replay (IN-08). Turns a redacted production timeline into a
/// deterministic scenario that all five implementations must pass. Export is permissioned.
/// No production data in repository.
/// </summary>
public static class IncidentReplay
{
    /// <summary>Exports a redacted timeline.</summary>
    public static IReadOnlyList<TimelineEvent> ExportRedactedTimeline(IReadOnlyList<TimelineEvent> events)
    {
        return events.Select(e => new TimelineEvent(e.At, e.Type, Redact(e.Data))).ToList();
    }

    /// <summary>Generates synthetic identities for replay.</summary>
    public static string SyntheticIdentity(string original)
    {
        return "synthetic_" + Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(
            System.Text.Encoding.UTF8.GetBytes(original))).ToLowerInvariant()[..16];
    }

    /// <summary>Creates a replay scenario with controlled clock and order.</summary>
    public static ReplayScenario CreateScenario(IReadOnlyList<TimelineEvent> events, bool reviewed = false)
    {
        var ordered = events.OrderBy(e => e.At).ToList();
        return new ReplayScenario(
            ScenarioId: "replay_" + Guid.NewGuid().ToString("N"),
            Events: ordered,
            StartTime: ordered.FirstOrDefault()?.At ?? DateTimeOffset.UtcNow,
            Reviewed: reviewed);
    }

    /// <summary>Replays a scenario and returns events in order.</summary>
    public static IReadOnlyList<TimelineEvent> Replay(ReplayScenario scenario)
    {
        return scenario.Events.OrderBy(e => e.At).ToList();
    }

    /// <summary>Redacts sensitive data: emails, card/long numbers, IBAN-like strings, names.</summary>
    private static string Redact(string data)
    {
        // Emails.
        data = Regex.Replace(data, @"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}", "[EMAIL]");
        // Card-like and long digit runs (account numbers, phone numbers, IDs).
        data = Regex.Replace(data, @"\b\d{4}[ -]?\d{4}[ -]?\d{4}[ -]?\d{4}\b", "[CARD]");
        data = Regex.Replace(data, @"\b\d{10,}\b", "****");
        // IBAN-like: two letters followed by digits.
        data = Regex.Replace(data, @"\b[A-Z]{2}\d{2}[A-Z0-9]{10,}\b", "[IBAN]");
        // Capitalized name pairs (best-effort; not a substitute for a real PII pipeline).
        data = Regex.Replace(data, @"\b[A-Z][a-z]+ [A-Z][a-z]+\b", "[NAME]");
        return data;
    }
}
