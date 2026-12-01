package dev.payvouch.core.reconciliation;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reconciliation matcher. Matches settlement records to internal operations by
 * reference, then amount + currency + date with declared tolerance.
 */
public final class ReconciliationMatcher {
    private ReconciliationMatcher() { }

    /** An internal operation record. */
    public record InternalRecord(String reference, long amountMinor, String currency, LocalDate date) { }

    public static final int DATE_TOLERANCE_DAYS = 3;

    public static List<ReconBreak> match(List<SettlementRecord> external, List<InternalRecord> internalRecords) {
        List<ReconBreak> breaks = new ArrayList<>();
        Set<Integer> matchedInternal = new HashSet<>();

        // Pass 1: match by reference.
        for (SettlementRecord ext : external) {
            int idx = findByReference(internalRecords, ext.reference(), matchedInternal);
            if (idx >= 0) {
                matchedInternal.add(idx);
                InternalRecord internalRec = internalRecords.get(idx);
                if (internalRec.amountMinor() != ext.amountMinor() || !internalRec.currency().equals(ext.currency()))
                    breaks.add(new ReconBreak("AMOUNT_MISMATCH", "finance", 0, ext.reference(),
                            ext.amountMinor(), ext.currency(),
                            "internal=" + internalRec.amountMinor() + " " + internalRec.currency()));
            } else {
                // Pass 2: match by amount + currency + date tolerance.
                int idx2 = findByAmountDate(internalRecords, ext, matchedInternal);
                if (idx2 >= 0) {
                    matchedInternal.add(idx2);
                    InternalRecord internalRec = internalRecords.get(idx2);
                    if (internalRec.amountMinor() != ext.amountMinor())
                        breaks.add(new ReconBreak("AMOUNT_MISMATCH", "finance", 0, ext.reference(),
                                ext.amountMinor(), ext.currency(),
                                "internal=" + internalRec.amountMinor() + " " + internalRec.currency()));
                } else {
                    breaks.add(new ReconBreak("MISSING_INTERNAL", "finance", 0, ext.reference(),
                            ext.amountMinor(), ext.currency(),
                            "external record has no internal match"));
                }
            }
        }

        // Internal records with no external match.
        for (int i = 0; i < internalRecords.size(); i++) {
            if (!matchedInternal.contains(i)) {
                InternalRecord rec = internalRecords.get(i);
                breaks.add(new ReconBreak("MISSING_EXTERNAL", "finance", 0, rec.reference(),
                        rec.amountMinor(), rec.currency(),
                        "internal record has no external match"));
            }
        }

        return breaks;
    }

    private static int findByReference(List<InternalRecord> records, String reference, Set<Integer> matched) {
        for (int i = 0; i < records.size(); i++) {
            if (matched.contains(i)) continue;
            if (records.get(i).reference().equalsIgnoreCase(reference)) return i;
        }
        return -1;
    }

    private static int findByAmountDate(List<InternalRecord> records, SettlementRecord ext, Set<Integer> matched) {
        for (int i = 0; i < records.size(); i++) {
            if (matched.contains(i)) continue;
            InternalRecord rec = records.get(i);
            if (rec.amountMinor() == ext.amountMinor() && rec.currency().equals(ext.currency())
                    && Math.abs(java.time.temporal.ChronoUnit.DAYS.between(rec.date(), ext.date())) <= DATE_TOLERANCE_DAYS)
                return i;
        }
        return -1;
    }
}
