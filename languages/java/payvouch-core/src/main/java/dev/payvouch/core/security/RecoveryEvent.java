package dev.payvouch.core.security;

import java.time.Instant;

/** Recovery event (password reset, device change). */
public record RecoveryEvent(
        String eventId,
        String userRef,
        String reason,
        Instant at,
        String trustedChannelNotified) { }
