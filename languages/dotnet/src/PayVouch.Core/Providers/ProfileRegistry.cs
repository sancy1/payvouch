namespace PayVouch.Core.Providers;

/// <summary>Live profile status. Expired or drifted facts become unsafe.</summary>
public enum ProfileLiveStatus { Live, Expired, Drifted, Unverified }

/// <summary>
/// Profile registry (IN-02). Computes the live status of a provider profile.
/// IN-01 (Execution Permit) reads the live profile status.
/// </summary>
public static class ProfileRegistry
{
    /// <summary>Returns the live status of a profile at the given time.</summary>
    public static ProfileLiveStatus GetLiveStatus(ProviderProfile? profile, DateTimeOffset now)
    {
        if (profile is null) return ProfileLiveStatus.Unverified;
        if (profile.ExpiresAt is not null && profile.ExpiresAt < now) return ProfileLiveStatus.Expired;
        if (profile.Drifted) return ProfileLiveStatus.Drifted;
        return ProfileLiveStatus.Live;
    }

    /// <summary>True only if the profile is live (not expired, drifted or unverified).</summary>
    public static bool IsLive(ProviderProfile? profile, DateTimeOffset now) =>
        GetLiveStatus(profile, now) == ProfileLiveStatus.Live;
}

/// <summary>
/// Drift sentinel (IN-02). Scheduled sandbox probes check the profile.
/// A probe can only tighten automatically, never loosen.
/// </summary>
public static class DriftSentinel
{
    /// <summary>
    /// Compares observed probe facts against the profile. Returns a tightened profile:
    /// mismatched facts are downgraded to Unverified, and safe_for_retry/safe_for_failover
    /// are cleared if critical facts drift. Never upgrades a fact.
    /// </summary>
    public static ProviderProfile ApplyProbe(ProviderProfile profile, IReadOnlyDictionary<string, string> observedFacts)
    {
        var tightenedFacts = new Dictionary<string, ProfileFact>(profile.Facts);
        var drifted = false;

        foreach (var (factName, observedValue) in observedFacts)
        {
            if (!tightenedFacts.TryGetValue(factName, out var fact)) continue;
            if (!string.Equals(fact.Value, observedValue, StringComparison.Ordinal))
            {
                // Drift: downgrade to Unverified. Never loosen.
                tightenedFacts[factName] = fact with { Status = ProfileFactStatus.Unverified, Evidence = fact.Evidence.Append("drift-detected").ToList() };
                drifted = true;
            }
        }

        var safeForRetry = profile.SafeForRetry && !drifted;
        var safeForFailover = profile.SafeForFailover && !drifted;

        return profile with
        {
            Facts = tightenedFacts,
            SafeForRetry = safeForRetry,
            SafeForFailover = safeForFailover,
            ProfileVersion = profile.ProfileVersion + 1, // drift creates a new version
            Drifted = drifted || profile.Drifted,
        };
    }
}
