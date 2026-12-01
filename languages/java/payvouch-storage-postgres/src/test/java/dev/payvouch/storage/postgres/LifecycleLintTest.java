package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** T-P0.4-S2-U: state table lint — no unreachable or contradictory rows. */
class LifecycleLintTest {

    private static final String[] TABLES = {
            "lifecycle-execution.csv",
            "lifecycle-amount.csv",
            "lifecycle-settlement.csv",
            "lifecycle-dispute.csv",
    };

    private static final String[] EVIDENCE_EVENTS = {
            "confirmed_success", "confirmed_rejection", "conclusive_absence"
    };

    private record Row(String from, String event, String to) { }

    private static String root() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("specification"))) {
            dir = dir.getParent();
        }
        if (dir == null) throw new IllegalStateException("repository root not found");
        return dir.toString();
    }

    private static List<Row> load(String file) throws IOException {
        List<Row> rows = new ArrayList<>();
        List<String> lines = Files.readAllLines(Paths.get(root(), "specification", file));
        for (int i = 1; i < lines.size(); i++) { // skip header
            String line = lines.get(i);
            if (line.isEmpty()) continue;
            String[] c = line.split(",", -1);
            rows.add(new Row(c[0], c[1], c[2]));
        }
        return rows;
    }

    @Test
    void noContradictoryRows() throws IOException {
        for (String file : TABLES) {
            List<Row> rows = load(file);
            Set<String> seen = new HashSet<>();
            for (Row r : rows)
                assertTrue(seen.add(r.from() + "+" + r.event()),
                        file + ": duplicate transition " + r.from() + "+" + r.event());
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
            // Tables are written with the initial state first (it may also be a target,
            // e.g. settlement_failed -> NONE).
            String initial = rows.get(0).from();
            Set<String> reached = new HashSet<>();
            reached.add(initial);
            ArrayDeque<String> frontier = new ArrayDeque<>();
            frontier.add(initial);
            while (!frontier.isEmpty()) {
                String cur = frontier.poll();
                for (Row r : rows) {
                    if (r.from().equals(cur) && reached.add(r.to())) frontier.add(r.to());
                }
            }
            Set<String> unreachable = new HashSet<>(states);
            unreachable.removeAll(reached);
            assertEquals(states, reached,
                    file + ": unreachable states: " + unreachable);
        }
    }

    @Test
    void noTransitionTurnsUnknownIntoFailureWithoutEvidence() throws IOException {
        // Execution dimension rule: UNKNOWN may only leave via confirmed_success,
        // confirmed_rejection or conclusive_absence — never via a bare failure event.
        String file = "lifecycle-execution.csv";
        List<Row> rows = load(file);
        for (Row r : rows) {
            if (!r.from().equals("UNKNOWN")) continue;
            boolean ok = false;
            for (String ev : EVIDENCE_EVENTS) if (ev.equals(r.event())) ok = true;
            assertTrue(ok, file + ": UNKNOWN --" + r.event() + "--> is not evidence-gated");
        }
    }
}
