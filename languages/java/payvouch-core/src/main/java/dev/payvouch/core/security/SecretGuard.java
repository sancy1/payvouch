package dev.payvouch.core.security;

import java.util.List;

/**
 * Refuses to start when a live provider key is used in a development environment.
 */
public final class SecretGuard {
    private static final List<String> LIVE_PREFIXES = List.of("sk_live_", "FLWSECK_LIVE-", "FLWPUBK_LIVE-");

    private SecretGuard() { }

    /**
     * @param environment the host environment name (e.g. "Development", "Production")
     * @param secret      the secret to check
     * @param secretName  name used in the error message (never the value)
     */
    public static void ensureNotLiveInDevelopment(String environment, SecretString secret, String secretName) {
        if (!"Development".equalsIgnoreCase(environment)) return;
        String value = secret.reveal();
        for (String prefix : LIVE_PREFIXES)
            if (value.startsWith(prefix))
                throw new IllegalStateException(
                        "Secret '" + secretName + "' looks like a LIVE provider key but the environment is Development. Refusing to start.");
    }
}
