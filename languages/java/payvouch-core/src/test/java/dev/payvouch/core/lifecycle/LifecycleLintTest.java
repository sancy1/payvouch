package dev.payvouch.core.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** T-P0.4-S2-U: state table lint — no unreachable or contradictory rows (ported from dotnet LifecycleLintTests). */
class LifecycleLintTest {

    private static Path root() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("specification"))) {
            dir = dir.getParent();
        }
        if (dir == null) throw new IllegalStateException("repository root not found");
        return dir;
    }

    private record Row(String from, String event, String to) { }

    private static List<Row> load(String file) throws IOException {
        List<Row> rows = new ArrayList<>();
        List<String> lines = Files.readAllLines(root().resolve("specification").resolve(file));
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isEmpty()) continue;
            String[] c = line.split(",", -1);
            rows.add(new Row(c[0], c[1], c[2]));
        }
        return rows;
    }

    private static final String[] TABLES = {
            "lifecycle-execution.csv", "lifecycle-amount.csv",
            "lifecycle-settlement.csv", "lifecycle-dispute.csv"};

    @Test
    void noContradictoryRows() throws IOException {
        for (String file : TABLES) {
            List<Row> rows = load(file);
            Set<String> seen = new HashSet<>();
            for (Row r : rows) {
                assertTrue(seen.add(r.from() + "|" + r.event()),
                        file + ": duplicate transition " + r.from() + "+" + r.event());
            }
        }
    }

    @Test
    void everyStateIsReachableFromTheInitialState() throws IOException {
        for (String file : TABLES) {
            List<Row> rows = load(file);
            Set<String> states = new HashSet<>();
            for (Row r : rows) {
                states.add(r.from());
                states.add(r.to());
            }
            String initial = rows.get(0).from();
            Set<String> reached = new HashSet<>();
            reached.add(initial);
            Queue<String> frontier = new ArrayDeque<>();
            frontier.add(initial);
            while (!frontier.isEmpty()) {
                String cur = frontier.poll();
                for (Row r : rows) {
                    if (r.from().equals(cur) && reached.add(r.to())) frontier.add(r.to());
                }
            }
            assertEquals(states, reached,
                    file + ": unreachable states: " + states.stream().filter(s -> !reached.contains(s)).toList());
        }
    }

    private static final Set<String> EVIDENCE_EVENTS = Set.of(
            "confirmed_success", "confirmed_rejection", "conclusive_absence");

    @Test
    void noTransitionTurnsUnknownIntoFailureWithoutEvidence() throws IOException {
        String file = "lifecycle-execution.csv";
        List<Row> rows = load(file);
        for (Row r : rows) {
            if (r.from().equals("UNKNOWN")) {
                assertTrue(EVIDENCE_EVENTS.contains(r.event()),
                        file + ": UNKNOWN -> " + r.event() + " without evidence");
            }
        }
    }
}
