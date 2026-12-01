package dev.payvouch.core.security;

import dev.payvouch.core.storage.TenantContext;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Authorization policy (PV-29). Deny by default; object-level checks ensure the
 * caller's tenant matches the record's tenant. No query without tenant context.
 */
public final class AuthorizationPolicy {
    // Action → required roles. Anything not listed is denied (deny by default).
    private static final Map<String, Set<Role>> REQUIRED_ROLES = Map.ofEntries(
            Map.entry("payment.initiate", EnumSet.of(Role.INITIATOR, Role.SERVICE)),
            Map.entry("payment.approve", EnumSet.of(Role.APPROVER)),
            Map.entry("payment.refund", EnumSet.of(Role.FINANCE_ADMIN)),
            Map.entry("payment.read", EnumSet.allOf(Role.class)),
            Map.entry("ledger.read", EnumSet.of(Role.FINANCE_ADMIN, Role.AUDITOR)),
            Map.entry("ledger.post", EnumSet.of(Role.FINANCE_ADMIN)),
            Map.entry("fuse.reset", EnumSet.of(Role.FINANCE_ADMIN)), // not the payment initiator
            Map.entry("budget.change", EnumSet.of(Role.FINANCE_ADMIN)),
            Map.entry("recon.resolve", EnumSet.of(Role.FINANCE_ADMIN)),
            Map.entry("audit.read", EnumSet.of(Role.AUDITOR, Role.FINANCE_ADMIN)));

    private AuthorizationPolicy() { }

    /** Authorizes an action for a tenant context with roles. Deny by default. */
    public static AuthDecision authorize(String action, TenantContext tenant, Set<Role> roles) {
        if (tenant.tenantId().equals(UUID.fromString("00000000-0000-0000-0000-000000000000")))
            return new AuthDecision(false, "no tenant context");
        Set<Role> required = REQUIRED_ROLES.get(action);
        if (required == null)
            return new AuthDecision(false, "unknown action '" + action + "' (deny by default)");
        if (roles.stream().noneMatch(required::contains))
            return new AuthDecision(false, "role not permitted for '" + action + "'");
        return new AuthDecision(true, "ok");
    }

    /** Object-level check: the record's tenant must match the caller's tenant. */
    public static AuthDecision checkTenant(TenantContext caller, UUID recordTenantId) {
        if (caller.tenantId().equals(UUID.fromString("00000000-0000-0000-0000-000000000000")))
            return new AuthDecision(false, "no tenant context");
        return caller.tenantId().equals(recordTenantId)
                ? new AuthDecision(true, "ok")
                : new AuthDecision(false, "cross-tenant access denied");
    }
}
