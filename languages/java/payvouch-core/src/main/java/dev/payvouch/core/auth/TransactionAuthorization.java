package dev.payvouch.core.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * Transaction-bound authorisation (PV-28). Binds an approval to the intent digest:
 * amount, currency, payee, merchant, operation and expiry. No approval without expiry.
 * This does not stop a deceived user approving a scam.
 */
public final class TransactionAuthorization {
    private TransactionAuthorization() { }

    /** Computes the intent digest from bound fields. */
    public static String computeDigest(AuthorizationBinding binding) {
        String canonical = binding.amountMinor() + "|" + binding.currency() + "|"
                + binding.payeeRef() + "|" + binding.merchantRef() + "|" + binding.operationRef();
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Creates a challenge from the intent digest and a single-use nonce. */
    public static AuthorizationChallenge createChallenge(AuthorizationBinding binding, Duration ttl, Instant now) {
        String digest = computeDigest(binding);
        String nonce = UUID.randomUUID().toString().replace("-", "");
        String displayed = "Pay " + binding.amountMinor() + " " + binding.currency()
                + " to " + binding.payeeRef() + " (merchant " + binding.merchantRef() + ")";
        return new AuthorizationChallenge(
                "auth_" + UUID.randomUUID().toString().replace("-", ""),
                digest, nonce, now.plus(ttl), displayed);
    }

    /** Creates an approval bound to a challenge. No approval without expiry. */
    public static AuthorizationApproval approve(AuthorizationChallenge challenge, Duration approvalTtl, Instant now) {
        if (!challenge.expiresAt().isAfter(now)) throw new IllegalStateException("challenge expired");
        return new AuthorizationApproval(
                "appr_" + UUID.randomUUID().toString().replace("-", ""),
                challenge.digest(), challenge.nonce(), now, now.plus(approvalTtl), false);
    }

    /**
     * Recomputes before execution: verifies the approval digest matches the current binding,
     * the nonce is single-use, and the approval is not expired.
     */
    public static boolean verifyBeforeExecution(AuthorizationApproval approval,
                                                AuthorizationBinding currentBinding, Instant now) {
        if (approval.used()) return false;
        if (!approval.expiresAt().isAfter(now)) return false;
        String currentDigest = computeDigest(currentBinding);
        return approval.digest().equals(currentDigest);
    }

    /** Marks an approval as used (single-use nonce). */
    public static AuthorizationApproval markUsed(AuthorizationApproval approval) {
        return new AuthorizationApproval(approval.approvalId(), approval.digest(), approval.nonce(),
                approval.approvedAt(), approval.expiresAt(), true);
    }
}
