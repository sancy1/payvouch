package dev.payvouch.core.fuse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.auth.MultiPartyApproval;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** T-P4.3-S1-U/I/S: Money-Flow Fuse complete (ported from dotnet MoneyFlowFuseTests). */
class MoneyFlowFuseTest {

    private static FuseBounds bounds() {
        return new FuseBounds(100000, 50000, 0.5, 3);
    }

    @Test
    void boundTests() {
        MoneyFlowFuse fuse = new MoneyFlowFuse(bounds());
        fuse.registerPayee("payee-1");
        Instant now = Instant.now();

        assertTrue(fuse.canPayout("payee-1", 10000, now));
        fuse.recordTransaction("payee-1", 10000, now);

        assertFalse(fuse.canPayout("payee-1", 95000, now));
        assertEquals(FuseState.OPEN, fuse.state());
    }

    @Test
    void newPayeeBound() {
        MoneyFlowFuse fuse = new MoneyFlowFuse(bounds());
        fuse.registerPayee("payee-1");
        Instant now = Instant.now();
        fuse.recordTransaction("payee-1", 40000, now);

        assertFalse(fuse.canPayout("payee-2", 40000, now));
    }

    @Test
    void resetApproval() {
        MoneyFlowFuse fuse = new MoneyFlowFuse(bounds());
        fuse.trip();
        MultiPartyApproval approval = new MultiPartyApproval("digest", "initiator", 2);
        Instant now = Instant.now();
        approval.addApproval("approver-1", now, Duration.ofMinutes(10));
        approval.addApproval("approver-2", now, Duration.ofMinutes(10));
        assertTrue(fuse.reset(approval, now));
        assertEquals(FuseState.CLOSED, fuse.state());
    }

    @Test
    void drainSimulationsStopAtAllBounds() {
        MoneyFlowFuse fuse = new MoneyFlowFuse(bounds());
        fuse.registerPayee("payee-1");
        Instant now = Instant.now();

        for (int i = 0; i < 10; i++) {
            if (!fuse.canPayout("payee-1", 10000, now)) break;
            fuse.recordTransaction("payee-1", 10000, now);
        }
        assertEquals(FuseState.OPEN, fuse.state());
    }

    @Test
    void tripAndApproveResetSmoke() {
        MoneyFlowFuse fuse = new MoneyFlowFuse(bounds());
        fuse.trip();
        MultiPartyApproval approval = new MultiPartyApproval("digest", "initiator", 2);
        Instant now = Instant.now();
        approval.addApproval("approver-1", now, Duration.ofMinutes(10));
        approval.addApproval("approver-2", now, Duration.ofMinutes(10));
        assertTrue(fuse.reset(approval, now));
    }
}
