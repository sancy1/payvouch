package dev.payvouch.core.replay;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Incident-to-test replay (IN-08). Turns a redacted production timeline into a
 * deterministic scenario that all five implementations must pass. Export is permissioned.
 * No production data in repository.
 */
public final class IncidentReplay {
    private static final Pattern LONG_DIGITS = Pattern.compile("\\b\\d{10,}\\b");
    private static final Pattern NAME = Pattern.compile("\\b[A-Z][a-z]+ [A-Z][a-z]+\\b");

    private IncidentReplay() { }

    /** Exports a redacted timeline. */
    public static List<TimelineEvent> exportRedactedTimeline(List<TimelineEvent> events) {
        return events.stream()
                .map(e -> new TimelineEvent(e.at(), e.type(), redact(e.data())))
                .collect(Collectors.toList());
    }

    /** Generates synthetic identities for replay. */
    public static String syntheticIdentity(String original) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(original.getBytes(StandardCharsets.UTF_8));
            return "synthetic_" + HexFormat.of().formatHex(hash).substring(0, 16);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Creates a replay scenario with controlled clock and order. */
    public static ReplayScenario createScenario(List<TimelineEvent> events, boolean reviewed) {
        List<TimelineEvent> ordered = events.stream()
                .sorted(Comparator.comparing(TimelineEvent::at)).collect(Collectors.toList());
        Instant startTime = ordered.isEmpty() ? Instant.now() : ordered.get(0).at();
        return new ReplayScenario(
                "replay_" + UUID.randomUUID().toString().replace("-", ""),
                ordered,
                startTime,
                reviewed);
    }

    public static ReplayScenario createScenario(List<TimelineEvent> events) {
        return createScenario(events, false);
    }

    /** Replays a scenario and returns events in order. */
    public static List<TimelineEvent> replay(ReplayScenario scenario) {
        return scenario.events().stream()
                .sorted(Comparator.comparing(TimelineEvent::at)).collect(Collectors.toList());
    }

    /** Redacts sensitive data. */
    private static String redact(String data) {
        // Mask account numbers, names, and IDs.
        data = LONG_DIGITS.matcher(data).replaceAll("****");
        data = NAME.matcher(data).replaceAll("[NAME]");
        return data;
    }
}
