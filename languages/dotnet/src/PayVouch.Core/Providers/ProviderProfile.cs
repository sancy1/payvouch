namespace PayVouch.Core.Providers;

public enum ProfileFactStatus { Unverified, Documented, Probed, DocumentedAndProbed }

public sealed record ProfileFact(string Value, ProfileFactStatus Status, IReadOnlyList<string> Evidence);

/// <summary>
/// A reviewed provider profile (conformance/provider-profiles/*/profile.yaml).
/// safe_for_retry / safe_for_failover gate Phase 2 retry and failover behaviour.
/// </summary>
public sealed record ProviderProfile(
    string Provider,
    int ProfileVersion,
    bool SafeForRetry,
    bool SafeForFailover,
    IReadOnlyDictionary<string, ProfileFact> Facts,
    DateTimeOffset? ReviewedAt = null,
    DateTimeOffset? ExpiresAt = null,
    bool Drifted = false);
