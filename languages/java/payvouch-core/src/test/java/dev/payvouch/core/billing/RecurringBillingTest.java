package dev.payvouch.core.billing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.HashSet;
import org.junit.jupiter.api.Test;

/** T-P5.2-S1-U/I/S: recurring billing and dunning (ported from dotnet RecurringBillingTests). */
class RecurringBillingTest {

    private static BillingSchedule schedule() {
        return new BillingSchedule("sched-1", "cust-1", "payee-1", 10000, "NGN",
                "MONTHLY", Instant.now(), "consent-1");
    }

    @Test
    void calendarEdgeCases() {
        BillingSchedule schedule = schedule();
        String op1 = RecurringBilling.operationIdentity(schedule.scheduleId(), "2026-11");
        String op2 = RecurringBilling.operationIdentity(schedule.scheduleId(), "2026-11");
        assertEquals(op1, op2);

        String op3 = RecurringBilling.operationIdentity(schedule.scheduleId(), "2026-12");
        assertNotEquals(op1, op3);
    }

    @Test
    void yearSimulation() {
        BillingSchedule schedule = schedule();
        HashSet<String> billed = new HashSet<>();
        for (int month = 1; month <= 12; month++) {
            String period = String.format("2026-%02d", month);
            Invoice invoice = RecurringBilling.generateInvoice(schedule, period);
            assertTrue(billed.add(invoice.invoiceId()));
        }
        assertEquals(12, billed.size());
    }

    @Test
    void oneCycleSmoke() {
        BillingSchedule schedule = schedule();
        Invoice invoice = RecurringBilling.generateInvoice(schedule, "2026-11");
        assertEquals("PENDING", invoice.status());
        assertEquals(10000, invoice.amountMinor());
    }

    @Test
    void dunningStages() {
        assertEquals(DunningStage.NONE, RecurringBilling.getDunningStage(0));
        assertEquals(DunningStage.REMINDER, RecurringBilling.getDunningStage(1));
        assertEquals(DunningStage.RETRY, RecurringBilling.getDunningStage(2));
        assertEquals(DunningStage.SUSPEND, RecurringBilling.getDunningStage(3));
        assertEquals(DunningStage.CANCEL, RecurringBilling.getDunningStage(4));
    }

    @Test
    void consentReferences() {
        BillingSchedule schedule = schedule();
        assertTrue(RecurringBilling.hasValidConsent(schedule, "consent-1"));
        assertFalse(RecurringBilling.hasValidConsent(schedule, "consent-2"));
        assertFalse(RecurringBilling.hasValidConsent(schedule, null));
    }
}
