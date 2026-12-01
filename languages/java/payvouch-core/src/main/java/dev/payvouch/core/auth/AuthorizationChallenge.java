package dev.payvouch.core.auth;

import java.time.Instant;

/** An authorisation challenge: digest + nonce + expiry. */
public record AuthorizationChallenge(
        String challengeId,
        String digest,
        String nonce,
        Instant expiresAt,
        String displayedText) { }
