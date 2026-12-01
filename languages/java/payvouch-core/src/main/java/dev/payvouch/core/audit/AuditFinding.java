package dev.payvouch.core.audit;

import java.time.Instant;

/** An audit finding. */
public record AuditFinding(FindingKind kind, String detail, Instant at) { }
