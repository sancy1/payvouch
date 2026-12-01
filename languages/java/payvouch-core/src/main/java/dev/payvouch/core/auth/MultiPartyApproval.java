package dev.payvouch.core.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Multi-party approval (PV-30). Requires two or more distinct authorised people
 * for large or sensitive actions. M-of-N bound to digest. Initiator excluded.
 * Approvals do not transfer between intent versions.
 */
public final class MultiPartyApproval {
    private final String digest;
    private final String initiatorId;
    private final int required;
    private final List<PartyApproval> approvals = new ArrayList<>();
    private final List<EmergencyOverride> overrides = new ArrayList<>();

    public MultiPartyApproval(String digest, String initiatorId, int required) {
        this.digest = digest;
        this.initiatorId = initiatorId;
        this.required = required;
    }

    /** Adds an approval. Initiator cannot approve own action. Duplicate approver rejected. */
    public synchronized boolean addApproval(String approverId, Instant now, Duration ttl) {
        if (approverId.equals(initiatorId)) return false; // initiator excluded
        if (approvals.stream().anyMatch(a -> a.approverId().equals(approverId) && !a.revoked())) return false;
        approvals.add(new PartyApproval(approverId, digest, now, now.plus(ttl)));
        return true;
    }

    /** Revokes an approval. */
    public synchronized boolean revokeApproval(String approverId) {
        for (int i = 0; i < approvals.size(); i++) {
            PartyApproval a = approvals.get(i);
            if (a.approverId().equals(approverId) && !a.revoked()) {
                approvals.set(i, new PartyApproval(a.approverId(), a.digest(), a.approvedAt(), a.expiresAt(), true));
                return true;
            }
        }
        return false;
    }

    /** Checks if quorum is met: enough distinct, non-revoked, non-expired approvals bound to digest. */
    public synchronized boolean isQuorumMet(Instant now) {
        long valid = approvals.stream()
                .filter(a -> !a.revoked() && a.expiresAt().isAfter(now) && a.digest().equals(digest))
                .count();
        return valid >= required;
    }

    /**
     * Records an emergency override for audit and alerting. Overrides NEVER satisfy
     * quorum: {@link #isQuorumMet} ignores them by design. An override is a signal for
     * human review, not an authorization bypass.
     */
    public synchronized void emergencyOverride(String justification, String approvedBy, Instant now) {
        overrides.add(new EmergencyOverride(
                "override_" + UUID.randomUUID().toString().replace("-", ""),
                digest, justification, now, approvedBy));
    }

    public synchronized List<EmergencyOverride> overrides() { return List.copyOf(overrides); }
    public synchronized List<PartyApproval> approvals() { return List.copyOf(approvals); }
}
