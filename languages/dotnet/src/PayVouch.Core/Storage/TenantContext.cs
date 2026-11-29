namespace PayVouch.Core.Storage;

/// <summary>
/// Mandatory tenant context. Every storage operation requires one; there is no
/// tenant-less query path (INV-14). Construct via <see cref="Create"/> which rejects empty IDs.
/// </summary>
public readonly record struct TenantContext
{
    public Guid TenantId { get; }

    private TenantContext(Guid tenantId) => TenantId = tenantId;

    public static TenantContext Create(Guid tenantId)
    {
        if (tenantId == Guid.Empty)
            throw new ArgumentException("Tenant ID must not be empty.", nameof(tenantId));
        return new TenantContext(tenantId);
    }

    public override string ToString() => $"TenantContext({TenantId})";
}
