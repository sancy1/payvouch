namespace PayVouch.Core.Audit;

/// <summary>Audit finding types.</summary>
public enum FindingKind { Duplicate, UnverifiedCallback, IllegalTransition, UnresolvedTimeout }

/// <summary>An audit finding.</summary>
public sealed record AuditFinding(FindingKind Kind, string Detail, DateTimeOffset At);

/// <summary>
/// Shadow Auditor (IN-07). Runs beside existing payment code, observes requests and webhooks
/// without changing them, and reports duplicates, unverified callbacks, illegal transitions
/// and unresolved timeouts. Collects no secrets. Cannot block or call providers.
/// </summary>
public sealed class ShadowAuditor
{
    private readonly List<AuditFinding> _findings = new();
    private readonly HashSet<string> _seenReferences = new(StringComparer.Ordinal);
    private readonly Dictionary<string, DateTimeOffset> _pendingTimeouts = new(StringComparer.Ordinal);

    /// <summary>Observes a request. Detects duplicates.</summary>
    public void ObserveRequest(string reference, DateTimeOffset now)
    {
        if (!_seenReferences.Add(reference))
            _findings.Add(new AuditFinding(FindingKind.Duplicate, $"duplicate reference: {reference}", now));
    }

    /// <summary>Observes a webhook. Detects unverified callbacks.</summary>
    public void ObserveWebhook(string eventId, bool verified, DateTimeOffset now)
    {
        if (!verified)
            _findings.Add(new AuditFinding(FindingKind.UnverifiedCallback, $"unverified webhook: {eventId}", now));
    }

    /// <summary>Observes a state transition. Detects illegal transitions.</summary>
    public void ObserveTransition(string operationRef, string fromState, string toState, DateTimeOffset now)
    {
        var legal = (fromState, toState) switch
        {
            ("CREATED", "DISPATCHING") => true,
            ("DISPATCHING", "ANSWERED") => true,
            ("DISPATCHING", "UNKNOWN") => true,
            ("ANSWERED", "SUCCEEDED") => true,
            ("ANSWERED", "FAILED") => true,
            ("UNKNOWN", "SUCCEEDED") => true,
            ("UNKNOWN", "FAILED") => true,
            _ => false,
        };
        if (!legal)
            _findings.Add(new AuditFinding(FindingKind.IllegalTransition, $"{operationRef}: {fromState} -> {toState}", now));
    }

    /// <summary>Records a timeout. Detects unresolved timeouts.</summary>
    public void RecordTimeout(string operationRef, DateTimeOffset now)
    {
        _pendingTimeouts[operationRef] = now;
    }

    /// <summary>Resolves a timeout.</summary>
    public void ResolveTimeout(string operationRef)
    {
        _pendingTimeouts.Remove(operationRef);
    }

    /// <summary>Checks for unresolved timeouts older than threshold.</summary>
    public void CheckUnresolvedTimeouts(TimeSpan threshold, DateTimeOffset now)
    {
        foreach (var (op, at) in _pendingTimeouts.ToList())
        {
            if (now - at > threshold)
                _findings.Add(new AuditFinding(FindingKind.UnresolvedTimeout, $"unresolved timeout: {op}", now));
        }
    }

    public IReadOnlyList<AuditFinding> Findings => _findings;
}
