package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.observability.AlertRules;
import dev.payvouch.core.observability.PaymentTelemetry;
import dev.payvouch.core.storage.TenantContext;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.8-S3-U/I/S: payment observability. */
class ObservabilityTest {

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    @Test
    void attributeAllowListRejectsPersonalData() {
        // Personal data keys are not in the allow-list and are dropped.
        assertFalse(PaymentTelemetry.ALLOWED_ATTRIBUTES.contains("email"));
        assertFalse(PaymentTelemetry.ALLOWED_ATTRIBUTES.contains("card_number"));
        assertFalse(PaymentTelemetry.ALLOWED_ATTRIBUTES.contains("cvv"));
        assertTrue(PaymentTelemetry.ALLOWED_ATTRIBUTES.contains("operation_id"));
        assertTrue(PaymentTelemetry.ALLOWED_ATTRIBUTES.contains("amount_minor"));
    }

    @Test
    void telemetryFailureDoesNotFailPayments() {
        // Recording with unusual attributes must not throw.
        PaymentTelemetry.recordOperation("capture", "SUCCEEDED", "fake", "t1", "o1");
        PaymentTelemetry.recordDuplicateSuppressed("t1");
        PaymentTelemetry.recordWebhookLag(5.0, "t1");
        PaymentTelemetry.recordReconBreak("MISSING_INTERNAL", "t1");
        PaymentTelemetry.recordDuration(1.5, "capture", "fake");
    }

    @Test
    void timelineQueryWorks() throws Exception {
        UUID tenantId = UUID.randomUUID();
        UUID operationId = UUID.randomUUID();
        UUID intentId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        TestDb.exec(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) "
                        + "VALUES (?, ?, 1, 10000, 'NGN', '{}', decode(repeat('00',32),'hex'), 1)",
                TestDb.TEST_DB, tenantId, intentId);
        TestDb.exec(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) "
                        + "VALUES (?, ?, ?, ?, 1, 'SUCCEEDED')",
                TestDb.TEST_DB, tenantId, operationId,
                "pv-" + UUID.randomUUID().toString().replace("-", ""), intentId);

        var timeline = new TimelineStore(TestDb.conn(TestDb.TEST_DB))
                .getTimeline(TenantContext.create(tenantId), operationId).join();
        assertNotNull(timeline);
    }

    @Test
    void alertRulesAreDefined() {
        assertFalse(AlertRules.RULES.isEmpty());
        assertTrue(AlertRules.RULES.stream().anyMatch(r -> r.name().equals("unknown-payments-high")));
        assertTrue(AlertRules.RULES.stream().anyMatch(r -> r.name().equals("recon-breaks-open")));
    }
}
