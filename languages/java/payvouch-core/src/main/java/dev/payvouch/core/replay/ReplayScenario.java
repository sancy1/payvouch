package dev.payvouch.core.replay;

import java.time.Instant;
import java.util.List;

/** A replay scenario. */
public record ReplayScenario(
        String scenarioId,
        List<TimelineEvent> events,
        Instant startTime,
        boolean reviewed) { }
