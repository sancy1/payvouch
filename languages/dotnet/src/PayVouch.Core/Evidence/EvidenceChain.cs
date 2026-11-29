namespace PayVouch.Core.Evidence;

public enum VerifyStatus { Ok, Tampered }

public sealed record VerifyResult(VerifyStatus Status, long? FirstBadSeq, string? Reason)
{
    public static readonly VerifyResult OkResult = new(VerifyStatus.Ok, null, null);
}

/// <summary>
/// Recomputes the hash chain and reports the first bad link (specification/evidence.md V-EV-2..4).
/// </summary>
public static class EvidenceChain
{
    public static VerifyResult Verify(IReadOnlyList<EvidenceEntry> entries)
    {
        string expectedPrev = EvidenceEntry.GenesisHash;
        long expectedSeq = 1;
        foreach (var entry in entries.OrderBy(e => e.Seq))
        {
            if (entry.Seq != expectedSeq)
                return new VerifyResult(VerifyStatus.Tampered, entry.Seq, $"sequence gap: expected {expectedSeq}, found {entry.Seq}");
            if (entry.PrevHash != expectedPrev)
                return new VerifyResult(VerifyStatus.Tampered, entry.Seq, "prev_hash mismatch");
            var recomputed = EvidenceEntry.ComputeHash(entry.PrevHash, entry.CanonicalWithoutHash());
            if (!string.Equals(recomputed, entry.EntryHash, StringComparison.Ordinal))
                return new VerifyResult(VerifyStatus.Tampered, entry.Seq, "entry_hash mismatch");
            expectedPrev = entry.EntryHash;
            expectedSeq++;
        }
        return VerifyResult.OkResult;
    }
}
