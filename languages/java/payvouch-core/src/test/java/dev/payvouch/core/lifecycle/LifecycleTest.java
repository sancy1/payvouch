package dev.payvouch.core.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** T-P1.4-S1-U: lifecycle state machine (pure-core tests ported from dotnet LifecycleTests; DB cases excluded). */
class LifecycleTest {

    @Test
    void everyStateEventPairIsTested() {
        for (LifecycleDimension dim : LifecycleDimension.values()) {
            List<TransitionRule> rules = LifecycleTables.allRules(dim);
            Set<String> states = LifecycleTables.knownStates(dim);
            List<String> events = rules.stream().map(TransitionRule::event).distinct().toList();
            for (String state : states) {
                for (String evt : events) {
                    TransitionRule rule = rules.stream()
                            .filter(r -> r.from().equals(state) && r.event().equals(evt))
                            .findFirst().orElse(null);
                    if (rule == null) {
                        assertNull(LifecycleTables.tryTransition(dim, state, evt));
                    } else {
                        assertEquals(rule.to(), LifecycleTables.tryTransition(dim, state, evt));
                    }
                }
            }
        }
    }

    @Test
    void illegalTransitionsAreRejected() {
        assertThrows(IllegalStateException.class, () -> LifecycleTables.requireTransition(
                LifecycleDimension.Execution, "CREATED", "confirmed_success"));
        assertThrows(IllegalStateException.class, () -> LifecycleTables.requireTransition(
                LifecycleDimension.Execution, "SUCCEEDED", "dispatch"));
        assertThrows(IllegalStateException.class, () -> LifecycleTables.requireTransition(
                LifecycleDimension.Amount, "FULL", "capture_full"));
        assertNull(LifecycleTables.tryTransition(LifecycleDimension.Dispute, "WON", "dispute_opened"));
    }

    @Test
    void randomLegalWalksNeverLeaveKnownStates() {
        Random random = new Random(7);
        for (LifecycleDimension dim : LifecycleDimension.values()) {
            List<TransitionRule> rules = LifecycleTables.allRules(dim);
            Map<String, List<TransitionRule>> byFrom = new HashMap<>();
            for (TransitionRule r : rules) byFrom.computeIfAbsent(r.from(), k -> new ArrayList<>()).add(r);
            String state = rules.get(0).from();
            for (int step = 0; step < 50; step++) {
                List<TransitionRule> options = byFrom.get(state);
                if (options == null || options.isEmpty()) break;
                TransitionRule rule = options.get(random.nextInt(options.size()));
                assertEquals(rule.to(), LifecycleTables.requireTransition(dim, state, rule.event()));
                state = rule.to();
                assertTrue(LifecycleTables.knownStates(dim).contains(state));
            }
        }
    }
}
