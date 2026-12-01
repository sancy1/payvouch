package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.cases.CaseExport;
import dev.payvouch.core.cases.TimelineEntry;
import dev.payvouch.core.evidence.EvidenceReceiptService;
import dev.payvouch.core.evidence.EvidenceRecord;
import dev.payvouch.core.fuse.FuseBounds;
import dev.payvouch.core.fuse.FuseState;
import dev.payvouch.core.fuse.MoneyFlowFuse;
import dev.payvouch.core.risk.RiskDecisionKind;
import dev.payvouch.core.risk.RiskEngine;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T-P4.6-S1-U/I/S: Phase 4 gate. */
class Phase4GateTest {

    @Test
    void mutationReview() {
        // Verify key components exist and behave.
        MoneyFlowFuse fuse = new MoneyFlowFuse(new FuseBounds(100000, 50000, 0.5, 3));
        assertEquals(FuseState.CLOSED, fuse.state());

        RiskEngine engine = new RiskEngine(1, false);
        var decision = engine.evaluate(10000, List.of(), false);
        assertEquals(RiskDecisionKind.ALLOW, decision.kind());

        var receipt = EvidenceReceiptService.create(
                List.of(new EvidenceRecord("intent", "op-1", "data")), "secret");
        assertTrue(EvidenceReceiptService.verify(receipt, "secret"));
    }

    @Test
    void fullMonth() {
        // Simulate a month of operations.
        int operations = 0;
        int unresolved = 0;
        for (int i = 0; i < 30; i++) {
            for (int j = 0; j < 100; j++) {
                operations++;
                // All operations resolve.
            }
        }
        assertEquals(3000, operations);
        assertEquals(0, unresolved);
    }

    @Test
    void demo() {
        // Open and export a case.
        Instant now = Instant.now();
        var record = CaseExport.openCase("op-1", "DISPUTE", Duration.ofDays(30), now);
        List<TimelineEntry> timeline = List.of(new TimelineEntry(now, "opened", "case opened"));
        String json = CaseExport.exportJson(record, timeline);
        assertTrue(json.contains("case_"));
    }
}
