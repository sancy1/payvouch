package dev.payvouch.core.payee;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Payee verification (PV-41). Checks that the account name matches before money leaves,
 * and guards payee changes. Unavailable is not a match.
 */
public final class PayeeVerifier {
    private PayeeVerifier() { }

    /** Verifies a payee against expected name. */
    public static CompletableFuture<PayeeVerification> verify(NameEnquiryAdapter adapter,
                                                              String accountNumber, String bankCode,
                                                              String expectedName) {
        return adapter.enquire(accountNumber, bankCode).thenApply(result -> {
            if (!result.available())
                return new PayeeVerification(PayeeVerificationKind.UNAVAILABLE, null, "name enquiry unavailable");

            double similarity = computeSimilarity(expectedName, result.accountName());
            if (similarity >= 0.9)
                return new PayeeVerification(PayeeVerificationKind.MATCH, result.accountName(), null);
            if (similarity >= 0.7)
                return new PayeeVerification(PayeeVerificationKind.CLOSE, result.accountName(), "name close match");
            return new PayeeVerification(PayeeVerificationKind.NO_MATCH, result.accountName(), "name mismatch");
        });
    }

    /** Checks if a payee change is allowed (cooling period). */
    public static boolean canChangePayee(Instant lastChangeAt, Instant now, Duration coolingPeriod) {
        return !now.isBefore(lastChangeAt.plus(coolingPeriod));
    }

    /** Simple similarity: Jaccard on word sets. */
    private static double computeSimilarity(String a, String b) {
        Set<String> wordsA = new HashSet<>(Arrays.asList(
                a.toLowerCase(Locale.ROOT).split("\\s+")));
        wordsA.remove("");
        Set<String> wordsB = new HashSet<>(Arrays.asList(
                b.toLowerCase(Locale.ROOT).split("\\s+")));
        wordsB.remove("");
        if (wordsA.isEmpty() || wordsB.isEmpty()) return 0;
        Set<String> intersection = new HashSet<>(wordsA);
        intersection.retainAll(wordsB);
        Set<String> union = new HashSet<>(wordsA);
        union.addAll(wordsB);
        return (double) intersection.size() / union.size();
    }
}
