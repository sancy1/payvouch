package dev.payvouch.core.replay;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T-P5.5-S1-U/I/S: incident-to-test replay (ported from dotnet IncidentReplayTests). */
class IncidentReplayTest {

    @Test
    void redaction() {
        List<TimelineEvent> events = List.of(
                new TimelineEvent(Instant.now(), "payment", "account 1234567890123 John Doe"));
        List<TimelineEvent> redacted = IncidentReplay.exportRedactedTimeline(events);
        assertFalse(redacted.get(0).data().contains("1234567890123"));
        assertFalse(redacted.get(0).data().contains("John Doe"));
        assertTrue(redacted.get(0).data().contains("****"));
    }

    @Test
    void replay() {
        Instant now = Instant.now();
        List<TimelineEvent> events = List.of(
                new TimelineEvent(now.minus(Duration.ofMinutes(5)), "intent", "created"),
                new TimelineEvent(now.minus(Duration.ofMinutes(2)), "webhook", "confirmed"),
                new TimelineEvent(now, "settlement", "settled"));
        ReplayScenario scenario = IncidentReplay.createScenario(events, true);
        List<TimelineEvent> replayed = IncidentReplay.replay(scenario);
        assertEquals(3, replayed.size());
        assertEquals("intent", replayed.get(0).type());
        assertEquals("settlement", replayed.get(2).type());
    }

    @Test
    void generateOneScenarioSmoke() {
        List<TimelineEvent> events = List.of(
                new TimelineEvent(Instant.now(), "payment", "test"));
        ReplayScenario scenario = IncidentReplay.createScenario(events);
        assertNotNull(scenario.scenarioId());
        assertEquals(1, scenario.events().size());
        assertFalse(scenario.reviewed());
    }

    @Test
    void syntheticIdentities() {
        String id1 = IncidentReplay.syntheticIdentity("user-123");
        String id2 = IncidentReplay.syntheticIdentity("user-123");
        assertEquals(id1, id2);
        assertTrue(id1.startsWith("synthetic_"));
        assertNotEquals("user-123", id1);
    }
}
