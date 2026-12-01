package dev.payvouch.core.fuse;

import dev.payvouch.core.auth.MultiPartyApproval;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Money-Flow Fuse (IN-05). A circuit breaker for outgoing value rather than for errors:
 * it pauses payouts and refunds when totals, rate, new-payee share or unknown outcomes
 * leave declared bounds. Complements bank and provider limits.
 */
public final class MoneyFlowFuse {
    private final FuseBounds bounds;
    private final List<Transaction> transactions = new ArrayList<>();
    private final Set<String> knownPayees = new HashSet<>();
    private int unknownOutcomes;
    private FuseState state = FuseState.CLOSED;

    private record Transaction(String payeeId, long amount, Instant at) { }

    public MoneyFlowFuse(FuseBounds bounds) {
        this.bounds = bounds;
    }

    public FuseState state() { return state; }

    /** Registers a known payee. */
    public void registerPayee(String payeeId) { knownPayees.add(payeeId); }

    /** Checks if a payout is allowed. Trips fuse if bounds exceeded. */
    public boolean canPayout(String payeeId, long amountMinor, Instant now) {
        if (state == FuseState.OPEN) return false;

        // Check bounds.
        long total = transactions.stream().mapToLong(Transaction::amount).sum();
        if (total + amountMinor > bounds.maxTotalMinor()) { trip(); return false; }

        long recent = transactions.stream()
                .filter(t -> now.isBefore(t.at().plusSeconds(3600)))
                .mapToLong(Transaction::amount).sum();
        if (recent + amountMinor > bounds.maxRatePerHourMinor()) { trip(); return false; }

        // New-payee share bound.
        if (!knownPayees.contains(payeeId)) {
            long newPayeeTotal = transactions.stream()
                    .filter(t -> !knownPayees.contains(t.payeeId()))
                    .mapToLong(Transaction::amount).sum();
            long totalAll = total + amountMinor;
            if (totalAll > 0 && (double) (newPayeeTotal + amountMinor) / totalAll > bounds.maxNewPayeeShare()) {
                trip();
                return false;
            }
        }

        // Unknown outcomes bound.
        if (unknownOutcomes >= bounds.maxUnknownOutcomes()) { trip(); return false; }

        return true;
    }

    /** Records a transaction. */
    public void recordTransaction(String payeeId, long amountMinor, Instant now) {
        transactions.add(new Transaction(payeeId, amountMinor, now));
    }

    /** Records an unknown outcome. */
    public void recordUnknownOutcome() { unknownOutcomes++; }

    /** Trips the fuse. */
    public void trip() { state = FuseState.OPEN; }

    /** Resets the fuse through multi-party approval (PV-30). */
    public boolean reset(MultiPartyApproval approval, Instant now) {
        if (!approval.isQuorumMet(now)) return false;
        state = FuseState.CLOSED;
        unknownOutcomes = 0;
        return true;
    }
}
