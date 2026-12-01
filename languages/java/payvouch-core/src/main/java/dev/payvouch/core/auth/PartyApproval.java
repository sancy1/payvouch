package dev.payvouch.core.auth;

import java.time.Instant;

/** A single approval in a multi-party quorum. */
public record PartyApproval(
        String approverId,
        String digest,
        Instant approvedAt,
        Instant expiresAt,
        boolean revoked) {

    public PartyApproval(String approverId, String digest, Instant approvedAt, Instant expiresAt) {
        this(approverId, digest, approvedAt, expiresAt, false);
    }
}
