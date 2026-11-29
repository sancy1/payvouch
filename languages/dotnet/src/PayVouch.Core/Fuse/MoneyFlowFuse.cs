using PayVouch.Core.Auth;

namespace PayVouch.Core.Fuse;

/// <summary>Money-Flow Fuse bounds.</summary>
public sealed record FuseBounds(
    long MaxTotalMinor,
    long MaxRatePerHourMinor,
    double MaxNewPayeeShare, // 0..1
    int MaxUnknownOutcomes);

/// <summary>Fuse state.</summary>
public enum FuseState { Closed, Open, HalfOpen }

/// <summary>
/// Money-Flow Fuse (IN-05). A circuit breaker for outgoing value rather than for errors:
/// it pauses payouts and refunds when totals, rate, new-payee share or unknown outcomes
/// leave declared bounds. Complements bank and provider limits.
/// </summary>
public sealed class MoneyFlowFuse
{
    private readonly FuseBounds _bounds;
    private readonly List<(string PayeeId, long Amount, DateTimeOffset At)> _transactions = new();
    private readonly HashSet<string> _knownPayees = new(StringComparer.Ordinal);
    private int _unknownOutcomes;
    private FuseState _state = FuseState.Closed;

    public MoneyFlowFuse(FuseBounds bounds)
    {
        _bounds = bounds;
    }

    public FuseState State => _state;

    /// <summary>Registers a known payee.</summary>
    public void RegisterPayee(string payeeId) => _knownPayees.Add(payeeId);

    /// <summary>Checks if a payout is allowed. Trips fuse if bounds exceeded.</summary>
    public bool CanPayout(string payeeId, long amountMinor, DateTimeOffset now)
    {
        if (_state == FuseState.Open) return false;

        // Check bounds.
        var total = _transactions.Sum(t => t.Amount);
        if (total + amountMinor > _bounds.MaxTotalMinor) { Trip(); return false; }

        var recent = _transactions.Where(t => now - t.At < TimeSpan.FromHours(1)).Sum(t => t.Amount);
        if (recent + amountMinor > _bounds.MaxRatePerHourMinor) { Trip(); return false; }

        // New-payee share bound.
        if (!_knownPayees.Contains(payeeId))
        {
            var newPayeeTotal = _transactions.Where(t => !_knownPayees.Contains(t.PayeeId)).Sum(t => t.Amount);
            var totalAll = total + amountMinor;
            if (totalAll > 0 && (double)(newPayeeTotal + amountMinor) / totalAll > _bounds.MaxNewPayeeShare) { Trip(); return false; }
        }

        // Unknown outcomes bound.
        if (_unknownOutcomes >= _bounds.MaxUnknownOutcomes) { Trip(); return false; }

        return true;
    }

    /// <summary>Records a transaction.</summary>
    public void RecordTransaction(string payeeId, long amountMinor, DateTimeOffset now)
    {
        _transactions.Add((payeeId, amountMinor, now));
    }

    /// <summary>Records an unknown outcome.</summary>
    public void RecordUnknownOutcome() => _unknownOutcomes++;

    /// <summary>Trips the fuse.</summary>
    public void Trip() => _state = FuseState.Open;

    /// <summary>Resets the fuse through multi-party approval (PV-30).</summary>
    public bool Reset(MultiPartyApproval approval, DateTimeOffset now)
    {
        if (!approval.IsQuorumMet(now)) return false;
        _state = FuseState.Closed;
        _unknownOutcomes = 0;
        return true;
    }
}
