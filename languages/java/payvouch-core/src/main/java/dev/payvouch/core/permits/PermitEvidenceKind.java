package dev.payvouch.core.permits;

/** Evidence kinds that may justify a second attempt (specification/permit.md). */
public enum PermitEvidenceKind {
    CONFIRMED_REJECTION,
    PROVEN_NEVER_DISPATCHED,
    CONFIRMED_CANCELLATION,
    CONCLUSIVE_ABSENCE,
    RESEND_SAFE
}
