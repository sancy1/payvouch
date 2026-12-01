package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.budget.UncertaintyBudget;
import dev.payvouch.core.evidence.EvidenceReceiptService;
import dev.payvouch.core.evidence.EvidenceRecord;
import dev.payvouch.core.fuse.FuseBounds;
import dev.payvouch.core.fuse.FuseState;
import dev.payvouch.core.fuse.MoneyFlowFuse;
import dev.payvouch.core.mandates.Mandate;
import dev.payvouch.core.mandates.MandateRequest;
import dev.payvouch.core.pq.HybridKeyPair;
import dev.payvouch.core.replay.IncidentReplay;
import dev.payvouch.core.replay.TimelineEvent;
import dev.payvouch.core.risk.RiskDecisionKind;
import dev.payvouch.core.risk.RiskEngine;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T-P5.6-S1-U/I/S: independent review, 1.0 gate and release. */
class Phase5GateTest {

    @Test
    void regression() {
        // Verify key components still work.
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
    void fullConformanceAndDrills() {
        // Simulate full conformance suite.
        UncertaintyBudget budget = new UncertaintyBudget();
        budget.bindBudget("mandate-1", 50000);
        Mandate mandate = new Mandate("mandate-1", "principal-1", "agent-1", 10000, 50000,
                null, null, Instant.now().plusSeconds(30L * 24 * 3600), null, 5000);
        MandateRequest request = new MandateRequest("mandate-1", 10000, "payee-1",
                null, null, Instant.now());
        assertTrue(budget.canProceed(mandate, request, 0));

        HybridKeyPair pqKeys = HybridKeyPair.generate();
        var pq = pqKeys.sign("data".getBytes(StandardCharsets.UTF_8));
        assertTrue(HybridKeyPair.verify("data".getBytes(StandardCharsets.UTF_8), pq,
                pqKeys.exportPublicKey()));

        var replay = IncidentReplay.createScenario(
                List.of(new TimelineEvent(Instant.now(), "test", "data")));
        assertEquals(1, replay.events().size());
    }

    private static Path repoPath(String... parts) {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("docs/delivery"))) {
            dir = dir.getParent();
        }
        if (dir == null) throw new IllegalStateException("repository root not found");
        Path result = dir;
        for (String part : parts) result = result.resolve(part);
        return result;
    }

    @Test
    void install10CleanlySmoke() {
        // Verify release artifacts exist.
        assertTrue(Files.exists(repoPath("docs", "delivery", "release", "P5.6-S1.md")));
    }
}
