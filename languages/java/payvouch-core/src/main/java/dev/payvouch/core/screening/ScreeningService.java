package dev.payvouch.core.screening;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Screening, KYC and monitoring adapters (PV-42). Connects sanctions, PEP, identity
 * and transaction-monitoring providers, with case records. Filing decisions stay
 * with the institution. No outbound payment while a required check is pending.
 */
public final class ScreeningService {
    private final ScreeningAdapter adapter;
    private final List<ScreeningResult> queue = new ArrayList<>();

    public ScreeningService(ScreeningAdapter adapter) {
        this.adapter = adapter;
    }

    /** Screens a party. Returns result; HOLD/REVIEW go to queue. */
    public CompletableFuture<ScreeningResult> screen(String partyRef) {
        return adapter.screen(partyRef).thenApply(result -> {
            if ("HOLD".equals(result.status()) || "REVIEW".equals(result.status()))
                queue.add(result);
            return result;
        });
    }

    /** Checks if a payment can proceed: no outbound while check pending. */
    public static boolean canProceed(String partyRef, ScreeningResult lastResult) {
        if (lastResult == null) return false; // no check = pending
        if ("HOLD".equals(lastResult.status()) || "REVIEW".equals(lastResult.status())) return false;
        return "CLEAR".equals(lastResult.status());
    }

    /** Gets the review queue. */
    public List<ScreeningResult> reviewQueue() {
        return List.copyOf(queue);
    }

    /** Exports case records. */
    public List<ScreeningResult> exportCases() {
        return List.copyOf(queue);
    }
}
