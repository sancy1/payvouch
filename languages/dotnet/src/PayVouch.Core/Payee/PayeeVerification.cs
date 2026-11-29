namespace PayVouch.Core.Payee;

/// <summary>Name-enquiry adapter for the first market.</summary>
public interface INameEnquiryAdapter
{
    Task<NameEnquiryResult> EnquireAsync(string accountNumber, string? bankCode, CancellationToken cancellationToken = default);
}

/// <summary>Name enquiry result.</summary>
public sealed record NameEnquiryResult(string AccountName, bool Available);

/// <summary>Payee verification result.</summary>
public enum PayeeVerificationKind { Match, Close, NoMatch, Unavailable }

/// <summary>Payee verification result with details.</summary>
public sealed record PayeeVerification(PayeeVerificationKind Kind, string? AccountName, string? Reason);

/// <summary>
/// Payee verification (PV-41). Checks that the account name matches before money leaves,
/// and guards payee changes. Unavailable is not a match.
/// </summary>
public static class PayeeVerifier
{
    /// <summary>Verifies a payee against expected name.</summary>
    public static async Task<PayeeVerification> VerifyAsync(INameEnquiryAdapter adapter, string accountNumber, string? bankCode, string expectedName, CancellationToken cancellationToken = default)
    {
        var result = await adapter.EnquireAsync(accountNumber, bankCode, cancellationToken).ConfigureAwait(false);
        if (!result.Available)
            return new PayeeVerification(PayeeVerificationKind.Unavailable, null, "name enquiry unavailable");

        var similarity = ComputeSimilarity(expectedName, result.AccountName);
        if (similarity >= 0.9) return new PayeeVerification(PayeeVerificationKind.Match, result.AccountName, null);
        if (similarity >= 0.7) return new PayeeVerification(PayeeVerificationKind.Close, result.AccountName, "name close match");
        return new PayeeVerification(PayeeVerificationKind.NoMatch, result.AccountName, "name mismatch");
    }

    /// <summary>Checks if a payee change is allowed (cooling period).</summary>
    public static bool CanChangePayee(DateTimeOffset lastChangeAt, DateTimeOffset now, TimeSpan coolingPeriod)
    {
        return now >= lastChangeAt + coolingPeriod;
    }

    /// <summary>Simple similarity: Jaccard on word sets.</summary>
    private static double ComputeSimilarity(string a, string b)
    {
        var wordsA = new HashSet<string>(a.ToLowerInvariant().Split(' ', StringSplitOptions.RemoveEmptyEntries));
        var wordsB = new HashSet<string>(b.ToLowerInvariant().Split(' ', StringSplitOptions.RemoveEmptyEntries));
        if (wordsA.Count == 0 || wordsB.Count == 0) return 0;
        var intersection = wordsA.Intersect(wordsB).Count();
        var union = wordsA.Union(wordsB).Count();
        return (double)intersection / union;
    }
}
