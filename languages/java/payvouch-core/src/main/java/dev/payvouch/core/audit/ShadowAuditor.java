package dev.payvouch.core.audit;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Shadow Auditor (IN-07). Runs beside existing payment code, observes requests and webhooks
 * without changing them, and reports duplicates, unverified callbacks, illegal transitions
 * and unresolved timeouts. Collects no secrets. Cannot block or call providers.
 */
public final class ShadowAuditor {
    private final List<AuditFinding> findings = new ArrayList<>();
    private final Set<String> seenReferences = new HashSet<>();
    private final Map<String, Instant> pendingTimeouts = new HashMap<>();

    /** Observes a request. Detects duplicates. */
    public void observeRequest(String reference, Instant now) {
        if (!seenReferences.add(reference))
            findings.add(new AuditFinding(FindingKind.DUPLICATE, "duplicate reference: " + reference, now));
    }

    /** Observes a webhook. Detects unverified callbacks. */
    public void observeWebhook(String eventId, boolean verified, Instant now) {
        if (!verified)
            findings.add(new AuditFinding(FindingKind.UNVERIFIED_CALLBACK, "unverified webhook: " + eventId, now));
    }

    /** Observes a state transition. Detects illegal transitions. */
    public void observeTransition(String operationRef, String fromState, String toState, Instant now) {
        boolean legal = switch (fromState + "->" + toState) {
            case "CREATED->DISPATCHING", "DISPATCHING->ANSWERED", "DISPATCHING->UNKNOWN",
                 "ANSWERED->SUCCEEDED", "ANSWERED->FAILED", "UNKNOWN->SUCCEEDED", "UNKNOWN->FAILED" -> true;
            default -> false;
        };
        if (!legal)
            findings.add(new AuditFinding(FindingKind.ILLEGAL_TRANSITION,
                    operationRef + ": " + fromState + " -> " + toState, now));
    }

    /** Records a timeout. Detects unresolved timeouts. */
    public void recordTimeout(String operationRef, Instant now) {
        pendingTimeouts.put(operationRef, now);
    }

    /** Resolves a timeout. */
    public void resolveTimeout(String operationRef) {
        pendingTimeouts.remove(operationRef);
    }

    /** Checks for unresolved timeouts older than threshold. */
    public void checkUnresolvedTimeouts(Duration threshold, Instant now) {
        for (Map.Entry<String, Instant> e : List.copyOf(pendingTimeouts.entrySet())) {
            if (now.isAfter(e.getValue().plus(threshold)))
                findings.add(new AuditFinding(FindingKind.UNRESOLVED_TIMEOUT,
                        "unresolved timeout: " + e.getKey(), now));
        }
    }

    public List<AuditFinding> findings() {
        return List.copyOf(findings);
    }
}
