package dev.payvouch.core.auth;

import java.time.Instant;

/** An approval bound to a digest. Single-use nonce. */
public record AuthorizationApproval(
        String approvalId,
        String digest,
        String nonce,
        Instant approvedAt,
        Instant expiresAt,
        boolean used) { }
