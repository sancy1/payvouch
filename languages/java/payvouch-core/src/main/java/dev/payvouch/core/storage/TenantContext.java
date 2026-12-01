package dev.payvouch.core.storage;

import java.util.UUID;

/**
 * Mandatory tenant context. Every storage operation requires one; there is no
 * tenant-less query path (INV-14). Construct via {@link #create} which rejects empty IDs.
 */
public record TenantContext(UUID tenantId) {

    public static TenantContext create(UUID tenantId) {
        if (tenantId == null || tenantId.equals(new UUID(0, 0)))
            throw new IllegalArgumentException("Tenant ID must not be empty.");
        return new TenantContext(tenantId);
    }

    @Override
    public String toString() { return "TenantContext(" + tenantId + ")"; }
}
