package dev.payvouch.core.screening;

import java.time.Instant;

/** Screening result with list version and time. */
public record ScreeningResult(
        String partyRef,
        String status, // CLEAR, HOLD, REVIEW
        String listVersion,
        Instant screenedAt,
        String reason) {

    public ScreeningResult(String partyRef, String status, String listVersion, Instant screenedAt) {
        this(partyRef, status, listVersion, screenedAt, null);
    }
}
