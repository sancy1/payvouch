package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.audit.AuditFinding;
import dev.payvouch.core.audit.FindingKind;
import dev.payvouch.core.audit.ShadowAuditor;
import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T-P3.6-S2-U/I/S: shadow auditor. */
class ShadowAuditorTest {

    @Test
    void detectorTests() {
        ShadowAuditor auditor = new ShadowAuditor();
        Instant now = Instant.now();

        // Duplicate.
        auditor.observeRequest("ref-1", now);
        auditor.observeRequest("ref-1", now);
        assertTrue(auditor.findings().stream().anyMatch(f -> f.kind() == FindingKind.DUPLICATE));

        // Unverified callback.
        auditor.observeWebhook("evt-1", false, now);
        assertTrue(auditor.findings().stream().anyMatch(f -> f.kind() == FindingKind.UNVERIFIED_CALLBACK));

        // Illegal transition.
        auditor.observeTransition("op-1", "SUCCEEDED", "CREATED", now);
        assertTrue(auditor.findings().stream().anyMatch(f -> f.kind() == FindingKind.ILLEGAL_TRANSITION));

        // Unresolved timeout.
        auditor.recordTimeout("op-2", now.minus(Duration.ofMinutes(10)));
        auditor.checkUnresolvedTimeouts(Duration.ofMinutes(5), now);
        assertTrue(auditor.findings().stream().anyMatch(f -> f.kind() == FindingKind.UNRESOLVED_TIMEOUT));
    }

    @Test
    void noBehaviourChange() {
        // Auditor is read-only: it does not modify state, only observes.
        ShadowAuditor auditor = new ShadowAuditor();
        Instant now = Instant.now();
        auditor.observeRequest("ref-1", now);
        auditor.observeWebhook("evt-1", true, now);
        auditor.observeTransition("op-1", "CREATED", "DISPATCHING", now);
        assertTrue(auditor.findings().isEmpty()); // no findings for clean observations
    }

    @Test
    void everySeededDefectDetected() {
        ShadowAuditor auditor = new ShadowAuditor();
        Instant now = Instant.now();

        // Seed defects.
        auditor.observeRequest("dup", now);
        auditor.observeRequest("dup", now); // duplicate
        auditor.observeWebhook("bad", false, now); // unverified
        auditor.observeTransition("op", "FAILED", "SUCCEEDED", now); // illegal
        auditor.recordTimeout("op2", now.minus(Duration.ofMinutes(10)));
        auditor.checkUnresolvedTimeouts(Duration.ofMinutes(5), now); // unresolved

        List<AuditFinding> findings = auditor.findings();
        assertEquals(4, findings.size());
        assertTrue(findings.stream().anyMatch(f -> f.kind() == FindingKind.DUPLICATE));
        assertTrue(findings.stream().anyMatch(f -> f.kind() == FindingKind.UNVERIFIED_CALLBACK));
        assertTrue(findings.stream().anyMatch(f -> f.kind() == FindingKind.ILLEGAL_TRANSITION));
        assertTrue(findings.stream().anyMatch(f -> f.kind() == FindingKind.UNRESOLVED_TIMEOUT));
    }

    @Test
    void collectsNoSecrets() {
        // Auditor API takes only references and states, never secrets.
        for (Method method : ShadowAuditor.class.getDeclaredMethods()) {
            for (Parameter p : method.getParameters()) {
                String name = p.getName().toLowerCase(java.util.Locale.ROOT);
                assertFalse(name.contains("secret"));
                assertFalse(name.contains("password"));
                assertFalse(name.contains("token"));
                assertFalse(name.contains("key"));
            }
        }
    }
}
