namespace PayVouch.Core.Screening;

/// <summary>Screening result with list version and time.</summary>
public sealed record ScreeningResult(
    string PartyRef,
    string Status, // CLEAR, HOLD, REVIEW
    string ListVersion,
    DateTimeOffset ScreenedAt,
    string? Reason = null);

/// <summary>Screening adapter interface.</summary>
public interface IScreeningAdapter
{
    Task<ScreeningResult> ScreenAsync(string partyRef, CancellationToken cancellationToken = default);
}

/// <summary>
/// Screening, KYC and monitoring adapters (PV-42). Connects sanctions, PEP, identity
/// and transaction-monitoring providers, with case records. Filing decisions stay
/// with the institution. No outbound payment while a required check is pending.
/// </summary>
public sealed class ScreeningService
{
    private readonly IScreeningAdapter _adapter;
    private readonly List<ScreeningResult> _queue = new();

    public ScreeningService(IScreeningAdapter adapter) => _adapter = adapter;

    /// <summary>Screens a party. Returns result; HOLD/REVIEW go to queue.</summary>
    public async Task<ScreeningResult> ScreenAsync(string partyRef, CancellationToken cancellationToken = default)
    {
        var result = await _adapter.ScreenAsync(partyRef, cancellationToken).ConfigureAwait(false);
        if (result.Status is "HOLD" or "REVIEW")
            _queue.Add(result);
        return result;
    }

    /// <summary>Checks if a payment can proceed: no outbound while check pending.</summary>
    public static bool CanProceed(string partyRef, ScreeningResult? lastResult)
    {
        if (lastResult is null) return false; // no check = pending
        if (lastResult.Status == "HOLD" || lastResult.Status == "REVIEW") return false;
        return lastResult.Status == "CLEAR";
    }

    /// <summary>Gets the review queue.</summary>
    public IReadOnlyList<ScreeningResult> ReviewQueue => _queue;

    /// <summary>Exports case records.</summary>
    public IReadOnlyList<ScreeningResult> ExportCases() => _queue.ToList();
}
