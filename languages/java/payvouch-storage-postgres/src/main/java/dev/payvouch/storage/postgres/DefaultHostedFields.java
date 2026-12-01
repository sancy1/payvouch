package dev.payvouch.storage.postgres;

import java.util.Set;

/** Default hosted fields config. Incompatible provider fails clearly. */
public final class DefaultHostedFields implements HostedFields {
    private static final Set<String> SUPPORTED_PROVIDERS =
            Set.of("paystack", "flutterwave", "fake");

    @Override
    public HostedFieldsConfig getConfig(String provider) {
        if (!SUPPORTED_PROVIDERS.contains(provider.toLowerCase(java.util.Locale.ROOT)))
            throw new IllegalStateException(
                    "provider '" + provider + "' does not support hosted fields");
        return new HostedFieldsConfig(provider,
                "https://" + provider + ".example.com/hosted-fields",
                "pk_test_" + provider);
    }
}
