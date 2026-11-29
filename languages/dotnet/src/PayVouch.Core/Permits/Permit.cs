namespace PayVouch.Core.Permits;

/// <summary>A single-use permit authorising one second attempt (specification/permit.md).</summary>
public sealed record Permit(
    Guid PermitId,
    Guid TenantId,
    Guid OperationId,
    byte[] IntentDigest,
    long AmountMinor,
    string Currency,
    string ProviderId,
    PermitEvidenceKind EvidenceKind,
    string EvidenceRef,
    DateTimeOffset ExpiresAt,
    DateTimeOffset? ConsumedAt,
    DateTimeOffset? RevokedAt)
{
    public bool IsOpen => ConsumedAt is null && RevokedAt is null && ExpiresAt > DateTimeOffset.UtcNow;
}
