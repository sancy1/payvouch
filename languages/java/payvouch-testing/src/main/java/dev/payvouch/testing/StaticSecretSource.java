package dev.payvouch.testing;

import dev.payvouch.core.security.SecretSource;
import dev.payvouch.core.security.SecretString;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Static secret source for tests. Never used in production configuration. */
public final class StaticSecretSource implements SecretSource {
    private final Map<String, SecretString> secrets = new HashMap<>();

    public StaticSecretSource(String[] names, String[] values) {
        if (names.length != values.length)
            throw new IllegalArgumentException("names and values must have the same length");
        for (int i = 0; i < names.length; i++)
            secrets.put(names[i], new SecretString(values[i]));
    }

    public StaticSecretSource(Map<String, String> secrets) {
        secrets.forEach((k, v) -> this.secrets.put(k, new SecretString(v)));
    }

    @Override
    public CompletableFuture<SecretString> get(String name) {
        SecretString s = secrets.get(name);
        if (s == null)
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Unknown secret '" + name + "'."));
        return CompletableFuture.completedFuture(s);
    }
}
