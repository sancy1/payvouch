package dev.payvouch.core.evidence;

import java.util.Comparator;
import java.util.List;

/**
 * Recomputes the hash chain and reports the first bad link (specification/evidence.md V-EV-2..4).
 */
public final class EvidenceChain {
    private EvidenceChain() { }

    public static VerifyResult verify(List<EvidenceEntry> entries) {
        String expectedPrev = EvidenceEntry.GENESIS_HASH;
        long expectedSeq = 1;
        List<EvidenceEntry> sorted = entries.stream()
                .sorted(Comparator.comparingLong(EvidenceEntry::seq)).toList();
        for (EvidenceEntry entry : sorted) {
            if (entry.seq() != expectedSeq)
                return new VerifyResult(VerifyStatus.TAMPERED, entry.seq(),
                        "sequence gap: expected " + expectedSeq + ", found " + entry.seq());
            if (!entry.prevHash().equals(expectedPrev))
                return new VerifyResult(VerifyStatus.TAMPERED, entry.seq(), "prev_hash mismatch");
            String recomputed = EvidenceEntry.computeHash(entry.prevHash(), entry.canonicalWithoutHash());
            if (!recomputed.equals(entry.entryHash()))
                return new VerifyResult(VerifyStatus.TAMPERED, entry.seq(), "entry_hash mismatch");
            expectedPrev = entry.entryHash();
            expectedSeq++;
        }
        return VerifyResult.OK_RESULT;
    }
}
