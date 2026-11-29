using PayVouch.Core.Storage;

namespace PayVouch.Core.Security;

/// <summary>Roles for tenant isolation and permissions (PV-29). Deny by default.</summary>
public enum Role { Initiator, Approver, FinanceAdmin, Auditor, Service }

/// <summary>An authorization decision.</summary>
public sealed record AuthDecision(bool Allowed, string Reason);

/// <summary>
/// Authorization policy (PV-29). Deny by default; object-level checks ensure the
/// caller's tenant matches the record's tenant. No query without tenant context.
/// </summary>
public static class AuthorizationPolicy
{
    // Action → required roles. Anything not listed is denied (deny by default).
    private static readonly Dictionary<string, Role[]> RequiredRoles = new(StringComparer.Ordinal)
    {
        ["payment.initiate"] = new[] { Role.Initiator, Role.Service },
        ["payment.approve"] = new[] { Role.Approver },
        ["payment.refund"] = new[] { Role.FinanceAdmin },
        ["payment.read"] = new[] { Role.Initiator, Role.Approver, Role.FinanceAdmin, Role.Auditor, Role.Service },
        ["ledger.read"] = new[] { Role.FinanceAdmin, Role.Auditor },
        ["ledger.post"] = new[] { Role.FinanceAdmin },
        ["fuse.reset"] = new[] { Role.FinanceAdmin }, // not the payment initiator
        ["budget.change"] = new[] { Role.FinanceAdmin },
        ["recon.resolve"] = new[] { Role.FinanceAdmin },
        ["audit.read"] = new[] { Role.Auditor, Role.FinanceAdmin },
    };

    /// <summary>Authorizes an action for a tenant context with roles. Deny by default.</summary>
    public static AuthDecision Authorize(string action, TenantContext tenant, IReadOnlySet<Role> roles)
    {
        if (tenant.TenantId == Guid.Empty) return new AuthDecision(false, "no tenant context");
        if (!RequiredRoles.TryGetValue(action, out var required))
            return new AuthDecision(false, $"unknown action '{action}' (deny by default)");
        if (!required.Any(roles.Contains))
            return new AuthDecision(false, $"role not permitted for '{action}'");
        return new AuthDecision(true, "ok");
    }

    /// <summary>Object-level check: the record's tenant must match the caller's tenant.</summary>
    public static AuthDecision CheckTenant(TenantContext caller, Guid recordTenantId)
    {
        if (caller.TenantId == Guid.Empty) return new AuthDecision(false, "no tenant context");
        return caller.TenantId == recordTenantId
            ? new AuthDecision(true, "ok")
            : new AuthDecision(false, "cross-tenant access denied");
    }
}
