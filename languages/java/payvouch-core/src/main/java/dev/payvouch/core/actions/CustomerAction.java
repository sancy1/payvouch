package dev.payvouch.core.actions;

import java.time.Instant;

/** A typed next action with expiry and resumption. */
public record CustomerAction(
        String actionId,
        ActionKind kind,
        String url,
        Instant expiresAt,
        String resumptionCode,
        String operationRef) { }
