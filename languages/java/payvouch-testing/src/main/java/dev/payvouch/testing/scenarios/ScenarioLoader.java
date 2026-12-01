package dev.payvouch.testing.scenarios;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Loads and validates conformance scenario YAML files. */
public final class ScenarioLoader {
    private static final Pattern ID_PATTERN = Pattern.compile("^C-\\d{3}$");

    private ScenarioLoader() { }

    @SuppressWarnings("uncnew SafeConstructor(new LoaderOptions())hecked")
    public static Scenario load(String yaml) {
        Yaml y = new Yaml();
        Map<String, Object> raw = y.load(yaml);
        if (raw == null) throw new ScenarioFormatException("empty scenario");

        Object idObj = raw.get("id");
        String id = idObj == null ? null : String.valueOf(idObj);
        if (id == null || !ID_PATTERN.matcher(id).matches())
            throw new ScenarioFormatException("bad scenario id: " + id);

        Object phaseObj = raw.get("phase");
        int phase;
        try {
            phase = phaseObj == null ? 0 : Integer.parseInt(String.valueOf(phaseObj));
        } catch (NumberFormatException e) {
            throw new ScenarioFormatException(id + ": phase out of range");
        }
        if (phase < 1 || phase > 6) throw new ScenarioFormatException(id + ": phase out of range");

        Object titleObj = raw.get("title");
        String title = titleObj == null ? null : String.valueOf(titleObj);
        if (title == null || title.isBlank())
            throw new ScenarioFormatException(id + ": missing title");

        List<String> features = toStringList(raw.get("features"));
        if (features.isEmpty()) throw new ScenarioFormatException(id + ": no features");
        List<String> given = toStringList(raw.get("given"));
        if (given.isEmpty()) throw new ScenarioFormatException(id + ": no given");
        List<String> when = toStringList(raw.get("when"));
        if (when.isEmpty()) throw new ScenarioFormatException(id + ": no when");

        Object expectObj = raw.get("expect");
        if (!(expectObj instanceof Map<?, ?> expectMap) || expectMap.isEmpty())
            throw new ScenarioFormatException(id + ": no expect");
        Map<String, Object> expect = new HashMap<>();
        expectMap.forEach((k, v) -> expect.put(String.valueOf(k), v));

        boolean fromReferenceDemo = Boolean.TRUE.equals(raw.get("fromReferenceDemo"))
                || Boolean.TRUE.equals(raw.get("from_reference_demo"));

        return new Scenario(id, phase, title, features, given, when, expect, fromReferenceDemo);
    }

    public static List<Scenario> loadDirectory(String path) {
        List<Scenario> scenarios = new ArrayList<>();
        try (Stream<Path> files = Files.list(Path.of(path))) {
            files.filter(f -> f.getFileName().toString().matches("C-.*\\.yaml"))
                    .sorted(Comparator.comparing(f -> f.getFileName().toString()))
                    .forEach(f -> {
                        try {
                            scenarios.add(load(Files.readString(f)));
                        } catch (IOException e) {
                            throw new ScenarioFormatException("cannot read " + f + ": " + e.getMessage());
                        }
                    });
        } catch (IOException e) {
            throw new ScenarioFormatException("cannot list " + path + ": " + e.getMessage());
        }
        return scenarios;
    }

    @SuppressWarnings("unchecked")
    private static List<String> toStringList(Object obj) {
        if (!(obj instanceof List<?> list)) return List.of();
        List<String> out = new ArrayList<>();
        for (Object item : list) out.add(String.valueOf(item));
        return out;
    }
}
