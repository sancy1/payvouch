package dev.payvouch.core.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** T-P3.5-S1-U/I/S: transaction-bound authorisation (ported from dotnet TransactionAuthorizationTests). */
class TransactionAuthorizationTest {

    private static AuthorizationBinding binding() {
        return binding(10000, "NGN", "payee-1", "merchant-1", "op-1");
    }

    private static AuthorizationBinding binding(long amount, String currency,
                                                String payee, String merchant, String op) {
        return new AuthorizationBinding(amount, currency, payee, merchant, op);
    }

    @Test
    void digestAndReplay() {
        AuthorizationBinding binding = binding();
        String digest1 = TransactionAuthorization.computeDigest(binding);
        String digest2 = TransactionAuthorization.computeDigest(binding);
        assertEquals(digest1, digest2);

        String digest3 = TransactionAuthorization.computeDigest(binding(20000, "NGN", "payee-1", "merchant-1", "op-1"));
        assertNotEquals(digest1, digest3);
    }

    @Test
    void challengeFromDigestAndNonce() {
        Instant now = Instant.now();
        AuthorizationChallenge challenge = TransactionAuthorization.createChallenge(
                binding(), Duration.ofMinutes(5), now);
        assertFalse(challenge.nonce().isEmpty());
        assertTrue(challenge.expiresAt().isAfter(now));
        assertTrue(challenge.displayedText().contains("10000"));
    }

    @Test
    void noApprovalWithoutExpiry() {
        Instant now = Instant.now();
        AuthorizationChallenge challenge = TransactionAuthorization.createChallenge(
                binding(), Duration.ofMinutes(5), now);
        AuthorizationApproval approval = TransactionAuthorization.approve(challenge, Duration.ofMinutes(10), now);
        assertTrue(approval.expiresAt().isAfter(approval.approvedAt()));
    }

    @Test
    void anyBoundFieldChangeInvalidatesApproval() {
        Instant now = Instant.now();
        AuthorizationBinding binding = binding();
        AuthorizationChallenge challenge = TransactionAuthorization.createChallenge(
                binding, Duration.ofMinutes(5), now);
        AuthorizationApproval approval = TransactionAuthorization.approve(challenge, Duration.ofMinutes(10), now);

        assertTrue(TransactionAuthorization.verifyBeforeExecution(approval, binding, now));
        assertFalse(TransactionAuthorization.verifyBeforeExecution(approval,
                binding(20000, "NGN", "payee-1", "merchant-1", "op-1"), now));
        assertFalse(TransactionAuthorization.verifyBeforeExecution(approval,
                binding(10000, "USD", "payee-1", "merchant-1", "op-1"), now));
        assertFalse(TransactionAuthorization.verifyBeforeExecution(approval,
                binding(10000, "NGN", "payee-2", "merchant-1", "op-1"), now));
        assertFalse(TransactionAuthorization.verifyBeforeExecution(approval,
                binding(10000, "NGN", "payee-1", "merchant-2", "op-1"), now));
        assertFalse(TransactionAuthorization.verifyBeforeExecution(approval,
                binding(10000, "NGN", "payee-1", "merchant-1", "op-2"), now));
    }

    @Test
    void singleUseNonce() {
        Instant now = Instant.now();
        AuthorizationBinding binding = binding();
        AuthorizationChallenge challenge = TransactionAuthorization.createChallenge(
                binding, Duration.ofMinutes(5), now);
        AuthorizationApproval approval = TransactionAuthorization.approve(challenge, Duration.ofMinutes(10), now);

        assertTrue(TransactionAuthorization.verifyBeforeExecution(approval, binding, now));
        AuthorizationApproval used = TransactionAuthorization.markUsed(approval);
        assertFalse(TransactionAuthorization.verifyBeforeExecution(used, binding, now));
    }

    @Test
    void expiredApprovalRejected() {
        Instant now = Instant.now();
        AuthorizationBinding binding = binding();
        AuthorizationChallenge challenge = TransactionAuthorization.createChallenge(
                binding, Duration.ofMinutes(5), now);
        AuthorizationApproval approval = TransactionAuthorization.approve(challenge, Duration.ofMinutes(1), now);
        Instant future = now.plus(Duration.ofMinutes(2));
        assertFalse(TransactionAuthorization.verifyBeforeExecution(approval, binding, future));
    }

    @Test
    void approveAndExecuteSmoke() {
        Instant now = Instant.now();
        AuthorizationBinding binding = binding();
        AuthorizationChallenge challenge = TransactionAuthorization.createChallenge(
                binding, Duration.ofMinutes(5), now);
        AuthorizationApproval approval = TransactionAuthorization.approve(challenge, Duration.ofMinutes(10), now);
        assertTrue(TransactionAuthorization.verifyBeforeExecution(approval, binding, now));
    }
}
