namespace PayVouch.Core.Auth;

/// <summary>A single approval in a multi-party quorum.</summary>
public sealed record PartyApproval(
    string ApproverId,
    string Digest,
    DateTimeOffset ApprovedAt,
    DateTimeOffset ExpiresAt,
    bool Revoked = false);

/// <summary>Emergency override record (logged).</summary>
public sealed record EmergencyOverride(
    string OverrideId,
    string Digest,
    string Justification,
    DateTimeOffset At,
    string ApprovedBy);

/// <summary>
/// Multi-party approval (PV-30). Requires two or more distinct authorised people
/// for large or sensitive actions. M-of-N bound to digest. Initiator excluded.
/// Approvals do not transfer between intent versions.
/// </summary>
public sealed class MultiPartyApproval
{
    private readonly string _digest;
    private readonly string _initiatorId;
    private readonly int _required;
    private readonly List<PartyApproval> _approvals = new();
    private readonly List<EmergencyOverride> _overrides = new();
    private readonly object _lock = new();

    public MultiPartyApproval(string digest, string initiatorId, int required)
    {
        _digest = digest;
        _initiatorId = initiatorId;
        _required = required;
    }

    /// <summary>Adds an approval. Initiator cannot approve own action. Duplicate approver rejected.</summary>
    public bool AddApproval(string approverId, DateTimeOffset now, TimeSpan ttl)
    {
        if (approverId == _initiatorId) return false; // initiator excluded
        lock (_lock)
        {
            if (_approvals.Any(a => a.ApproverId == approverId && !a.Revoked)) return false; // repeated rejected
            _approvals.Add(new PartyApproval(approverId, _digest, now, now + ttl));
            return true;
        }
    }

    /// <summary>Revokes an approval.</summary>
    public bool RevokeApproval(string approverId)
    {
        lock (_lock)
        {
            var approval = _approvals.FirstOrDefault(a => a.ApproverId == approverId && !a.Revoked);
            if (approval is null) return false;
            _approvals.Remove(approval);
            _approvals.Add(approval with { Revoked = true });
            return true;
        }
    }

    /// <summary>Checks if quorum is met: enough distinct, non-revoked, non-expired approvals bound to digest.</summary>
    public bool IsQuorumMet(DateTimeOffset now)
    {
        lock (_lock)
        {
            var valid = _approvals.Count(a => !a.Revoked && a.ExpiresAt > now && a.Digest == _digest);
            return valid >= _required;
        }
    }

    /// <summary>Logs an emergency override. Override alerts.</summary>
    public void EmergencyOverride(string justification, string approvedBy, DateTimeOffset now)
    {
        lock (_lock)
        {
            _overrides.Add(new EmergencyOverride(
                OverrideId: "override_" + Guid.NewGuid().ToString("N"),
                Digest: _digest,
                Justification: justification,
                At: now,
                ApprovedBy: approvedBy));
        }
    }

    public IReadOnlyList<EmergencyOverride> Overrides => _overrides;
    public IReadOnlyList<PartyApproval> Approvals => _approvals;
}
