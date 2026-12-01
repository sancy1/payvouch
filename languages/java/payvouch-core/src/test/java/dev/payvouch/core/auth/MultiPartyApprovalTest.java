package dev.payvouch.core.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** T-P3.5-S3-U/I/S: multi-party approval (ported from dotnet MultiPartyApprovalTests). */
class MultiPartyApprovalTest {

    @Test
    void quorumTests() {
        MultiPartyApproval approval = new MultiPartyApproval("digest-1", "initiator", 2);
        Instant now = Instant.now();

        approval.addApproval("approver-1", now, Duration.ofMinutes(10));
        assertFalse(approval.isQuorumMet(now));

        approval.addApproval("approver-2", now, Duration.ofMinutes(10));
        assertTrue(approval.isQuorumMet(now));
    }

    @Test
    void initiatorExcluded() {
        MultiPartyApproval approval = new MultiPartyApproval("digest-1", "initiator", 2);
        Instant now = Instant.now();
        assertFalse(approval.addApproval("initiator", now, Duration.ofMinutes(10)));
    }

    @Test
    void repeatedApprovalRejected() {
        MultiPartyApproval approval = new MultiPartyApproval("digest-1", "initiator", 2);
        Instant now = Instant.now();
        assertTrue(approval.addApproval("approver-1", now, Duration.ofMinutes(10)));
        assertFalse(approval.addApproval("approver-1", now, Duration.ofMinutes(10)));
    }

    @Test
    void expiredApprovalsRejected() {
        MultiPartyApproval approval = new MultiPartyApproval("digest-1", "initiator", 2);
        Instant now = Instant.now();
        approval.addApproval("approver-1", now, Duration.ofMinutes(1));
        approval.addApproval("approver-2", now, Duration.ofMinutes(1));
        Instant future = now.plus(Duration.ofMinutes(2));
        assertFalse(approval.isQuorumMet(future));
    }

    @Test
    void revocation() {
        MultiPartyApproval approval = new MultiPartyApproval("digest-1", "initiator", 2);
        Instant now = Instant.now();
        approval.addApproval("approver-1", now, Duration.ofMinutes(10));
        approval.addApproval("approver-2", now, Duration.ofMinutes(10));
        assertTrue(approval.isQuorumMet(now));
        approval.revokeApproval("approver-1");
        assertFalse(approval.isQuorumMet(now));
    }

    @Test
    void concurrentApprovals() throws Exception {
        MultiPartyApproval approval = new MultiPartyApproval("digest-1", "initiator", 2);
        Instant now = Instant.now();
        Thread t1 = new Thread(() -> approval.addApproval("approver-1", now, Duration.ofMinutes(10)));
        Thread t2 = new Thread(() -> approval.addApproval("approver-2", now, Duration.ofMinutes(10)));
        t1.start(); t2.start();
        t1.join(); t2.join();
        assertTrue(approval.isQuorumMet(now));
    }

    @Test
    void emergencyOverrideLogged() {
        MultiPartyApproval approval = new MultiPartyApproval("digest-1", "initiator", 2);
        Instant now = Instant.now();
        approval.emergencyOverride("urgent payment", "admin-1", now);
        assertEquals(1, approval.overrides().size());
        assertEquals("urgent payment", approval.overrides().get(0).justification());
    }

    @Test
    void twoPersonApprovalSmoke() {
        MultiPartyApproval approval = new MultiPartyApproval("digest-1", "initiator", 2);
        Instant now = Instant.now();
        approval.addApproval("approver-1", now, Duration.ofMinutes(10));
        approval.addApproval("approver-2", now, Duration.ofMinutes(10));
        assertTrue(approval.isQuorumMet(now));
    }
}
