package dev.payvouch.core.cases;

import java.time.Instant;

/** A case record. */
public record CaseRecord(
        String caseId,
        String operationRef,
        String type, // DISPUTE, SCAM_REPORT, REGULATORY
        Instant openedAt,
        Instant deadline,
        String status) { } // OPEN, CLOSED
