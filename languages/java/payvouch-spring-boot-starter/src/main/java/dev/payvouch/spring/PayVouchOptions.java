package dev.payvouch.spring;

import dev.payvouch.core.providers.ProviderProfile;
import java.util.UUID;

/**
 * PayVouch options. Phase 1 is single-tenant: one tenant id per deployment.
 *
 * @param tenantId        the single tenant this deployment serves
 * @param connectionString PostgreSQL connection string
 * @param profile         optional provider profile; when set, webhook providerId is validated against it
 * @param apiKey          optional API key required on charge/status endpoints (header X-PayVouch-Key).
 *                        When null, endpoints are unauthenticated — the host application MUST protect them itself.
 */
public record PayVouchOptions(UUID tenantId, String connectionString,
                              ProviderProfile profile, String apiKey) {

    public PayVouchOptions(UUID tenantId, String connectionString) {
        this(tenantId, connectionString, null, null);
    }

    public PayVouchOptions(UUID tenantId, String connectionString, ProviderProfile profile) {
        this(tenantId, connectionString, profile, null);
    }
}
