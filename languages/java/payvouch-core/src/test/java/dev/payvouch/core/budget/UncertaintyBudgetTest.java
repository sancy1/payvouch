package dev.payvouch.core.budget;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.mandates.Mandate;
import dev.payvouch.core.mandates.MandateRequest;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** T-P5.3-S2-U/I/S: uncertainty-aware budget, complete (ported from dotnet UncertaintyBudgetTests). */
class UncertaintyBudgetTest {

    private static Mandate mandate() {
        return new Mandate("mandate-1", "principal-1", "agent-1",
                10000, 50000, null, null,
                Instant.now().plus(Duration.ofDays(30)), null, 5000);
    }

    @Test
    void properties() {
        UncertaintyBudget budget = new UncertaintyBudget();
        budget.bindBudget("mandate-1", 50000);

        assertTrue(budget.reserve("mandate-1", 10000));
        BudgetState state = budget.getState("mandate-1");
        assertNotNull(state);
        assertEquals(10000, state.reservedMinor());

        budget.markSpent("mandate-1", 10000);
        state = budget.getState("mandate-1");
        assertEquals(0, state.reservedMinor());
        assertEquals(10000, state.spentMinor());

        budget.reserve("mandate-1", 10000);
        budget.markUnresolved("mandate-1", 10000);
        state = budget.getState("mandate-1");
        assertEquals(10000, state.unresolvedMinor());

        budget.markFailed("mandate-1", 10000);
        state = budget.getState("mandate-1");
        assertEquals(0, state.unresolvedMinor());
    }

    @Test
    void mandatePlusBudget() {
        UncertaintyBudget budget = new UncertaintyBudget();
        budget.bindBudget("mandate-1", 50000);
        Mandate mandate = mandate();
        Instant now = Instant.now();

        MandateRequest request = new MandateRequest("mandate-1", 10000, "payee-1", null, null, now);
        assertTrue(budget.canProceed(mandate, request, 0));

        budget.reserve("mandate-1", 10000);
        budget.markUnresolved("mandate-1", 10000);

        MandateRequest request2 = new MandateRequest("mandate-1", 45000, "payee-1", null, null, now);
        assertFalse(budget.canProceed(mandate, request2, 0)); // 10000 unresolved + 45000 > 50000
    }

    @Test
    void exhaustAMandateSmoke() {
        UncertaintyBudget budget = new UncertaintyBudget();
        budget.bindBudget("mandate-1", 30000);
        Mandate mandate = mandate();
        Instant now = Instant.now();

        for (int i = 0; i < 3; i++) {
            MandateRequest request = new MandateRequest("mandate-1", 10000, "payee-1", null, null, now);
            assertTrue(budget.canProceed(mandate, request, 0));
            budget.reserve("mandate-1", 10000);
            budget.markUnresolved("mandate-1", 10000);
        }

        MandateRequest request4 = new MandateRequest("mandate-1", 10000, "payee-1", null, null, now);
        assertFalse(budget.canProceed(mandate, request4, 0));
    }
}
