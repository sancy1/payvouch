package dev.payvouch.providers;

import dev.payvouch.core.providers.ProfileFact;
import dev.payvouch.core.providers.ProfileFactStatus;
import dev.payvouch.core.providers.ProviderProfile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Loads provider profiles from YAML (conformance/provider-profiles/&lt;provider&gt;/profile.yaml). */
public final class ProviderProfileLoader {
    private static final Pattern STATUS_PATTERN =
            Pattern.compile("^(unverified|documented|probed|documented_and_probed)$");

    private ProviderProfileLoader() { }

    @SuppressWarnings("unchecked")
    public static ProviderProfile load(String yaml) {
        Yaml y = new Yaml(new SafeConstructor(new LoaderOptions()));
        Map<String, Object> raw = y.load(yaml);
        if (raw == null) throw new IllegalStateException("Empty provider profile.");

        Object provider = raw.get("provider");
        if (provider == null) throw new IllegalStateException("Profile missing provider.");
        int profileVersion = raw.get("profile_version") instanceof Number n ? n.intValue() : 0;
        boolean safeForRetry = Boolean.TRUE.equals(raw.get("safe_for_retry"));
        boolean safeForFailover = Boolean.TRUE.equals(raw.get("safe_for_failover"));

        Map<String, ProfileFact> facts = new HashMap<>();
        Object factsObj = raw.get("facts");
        if (factsObj instanceof Map<?, ?> factsMap) {
            for (Map.Entry<?, ?> entry : factsMap.entrySet()) {
                String key = String.valueOf(entry.getKey());
                if (!(entry.getValue() instanceof Map<?, ?> factMap)) continue;
                Object statusObj = factMap.get("status");
                String status = statusObj == null ? "" : String.valueOf(statusObj);
                if (!STATUS_PATTERN.matcher(status).matches())
                    throw new IllegalStateException(
                            "Profile fact '" + key + "' has invalid status '" + status + "'.");
                Object value = factMap.get("value");
                Object evidence = factMap.get("evidence");
                List<String> evidenceList = evidence instanceof List<?> l
                        ? l.stream().map(String::valueOf).toList() : List.of();
                facts.put(key, new ProfileFact(
                        value == null ? "unverified" : String.valueOf(value),
                        switch (status) {
                            case "unverified" -> ProfileFactStatus.UNVERIFIED;
                            case "documented" -> ProfileFactStatus.DOCUMENTED;
                            case "probed" -> ProfileFactStatus.PROBED;
                            case "documented_and_probed" -> ProfileFactStatus.DOCUMENTED_AND_PROBED;
                            default -> throw new IllegalStateException(
                                    "Profile fact '" + key + "' has invalid status '" + status + "'.");
                        },
                        evidenceList));
            }
        }

        return new ProviderProfile(String.valueOf(provider), profileVersion, safeForRetry, safeForFailover, facts);
    }

    public static ProviderProfile loadFile(String path) {
        try {
            return load(Files.readString(Path.of(path)));
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read profile file: " + path, e);
        }
    }
}
