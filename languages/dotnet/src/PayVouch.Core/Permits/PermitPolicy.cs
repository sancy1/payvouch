using PayVouch.Core.Providers;

namespace PayVouch.Core.Permits;

/// <summary>Evidence kinds that may justify a second attempt (specification/permit.md).</summary>
public enum PermitEvidenceKind
{
    ConfirmedRejection,
    ProvenNeverDispatched,
    ConfirmedCancellation,
    ConclusiveAbsence,
    ResendSafe,
}

/// <summary>
/// Decides whether a permit may be issued for a provider profile and evidence kind.
/// An unverified profile yields no permit, ever. Conclusive absence requires the
/// profile's not_found_conclusive fact to be documented or better. Resend-safe requires
/// the profile to document that a resend with the same reference cannot execute twice.
/// </summary>
public static class PermitPolicy
{
    public static bool CanIssue(ProviderProfile? profile, PermitEvidenceKind kind)
    {
        if (profile is null) return false;
        // IN-01 reads the live profile status: expired or drifted profiles yield no permit.
        if (!ProfileRegistry.IsLive(profile, DateTimeOffset.UtcNow)) return false;
        return kind switch
        {
            PermitEvidenceKind.ConfirmedRejection => true,
            PermitEvidenceKind.ProvenNeverDispatched => true,
            PermitEvidenceKind.ConfirmedCancellation => true,
            PermitEvidenceKind.ConclusiveAbsence => FactAtLeast(profile, "not_found_conclusive", ProfileFactStatus.Documented),
            PermitEvidenceKind.ResendSafe => FactAtLeast(profile, "concurrent_same_reference", ProfileFactStatus.Documented)
                || FactAtLeast(profile, "initiate_idempotency", ProfileFactStatus.Documented),
            _ => false,
        };
    }

    private static bool FactAtLeast(ProviderProfile profile, string fact, ProfileFactStatus minimum)
    {
        if (!profile.Facts.TryGetValue(fact, out var f)) return false;
        return f.Status >= minimum;
    }
}
