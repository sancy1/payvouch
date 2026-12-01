package dev.payvouch.core.lifecycle;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Transition tables generated from specification/lifecycle-*.csv (classpath resources).
 * No hand-edited transitions: the tables are the only source of legal moves.
 */
public final class LifecycleTables {
    private static final Map<LifecycleDimension, Map<TransitionKey, String>> TRANSITIONS = new EnumMap<>(LifecycleDimension.class);
    private static final Map<LifecycleDimension, Set<String>> STATES = new EnumMap<>(LifecycleDimension.class);

    private record TransitionKey(String from, String event) { }

    static {
        for (LifecycleDimension dim : LifecycleDimension.values()) {
            List<TransitionRule> rules = load(dim);
            Map<TransitionKey, String> map = new HashMap<>();
            Set<String> states = new HashSet<>();
            for (TransitionRule r : rules) {
                map.put(new TransitionKey(r.from(), r.event()), r.to());
                states.add(r.from());
                states.add(r.to());
            }
            TRANSITIONS.put(dim, Map.copyOf(map));
            STATES.put(dim, Set.copyOf(states));
        }
    }

    private LifecycleTables() { }

    private static List<TransitionRule> load(LifecycleDimension dimension) {
        String file = switch (dimension) {
            case Execution -> "lifecycle-execution.csv";
            case Amount -> "lifecycle-amount.csv";
            case Settlement -> "lifecycle-settlement.csv";
            case Dispute -> "lifecycle-dispute.csv";
        };
        List<TransitionRule> rules = new ArrayList<>();
        try (InputStream in = LifecycleTables.class.getResourceAsStream("/" + file)) {
            if (in == null) throw new IllegalStateException(file + " resource missing");
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            boolean first = true;
            while ((line = reader.readLine()) != null) {
                if (first) { first = false; continue; } // header
                if (line.isBlank()) continue;
                String[] parts = line.split(",", 4);
                rules.add(new TransitionRule(parts[0].trim(), parts[1].trim(), parts[2].trim()));
            }
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
        return rules;
    }

    /** Returns the target state for a legal transition, or null if illegal. */
    public static String tryTransition(LifecycleDimension dimension, String from, String eventName) {
        return TRANSITIONS.get(dimension).get(new TransitionKey(from, eventName));
    }

    /** All legal (from, event, to) triples for exhaustive testing. */
    public static List<TransitionRule> allRules(LifecycleDimension dimension) {
        List<TransitionRule> rules = new ArrayList<>();
        for (Map.Entry<TransitionKey, String> e : TRANSITIONS.get(dimension).entrySet())
            rules.add(new TransitionRule(e.getKey().from(), e.getKey().event(), e.getValue()));
        return rules;
    }

    /** All known states for a dimension (from and to values in the table). */
    public static Set<String> knownStates(LifecycleDimension dimension) {
        return STATES.get(dimension);
    }

    /** Throws unless the transition is legal. */
    public static String requireTransition(LifecycleDimension dimension, String from, String eventName) {
        String to = tryTransition(dimension, from, eventName);
        if (to == null)
            throw new IllegalStateException("Illegal " + dimension + " transition: " + from + " --" + eventName + "-->");
        return to;
    }
}
