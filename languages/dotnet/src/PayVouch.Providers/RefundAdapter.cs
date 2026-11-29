using PayVouch.Core.Providers;

namespace PayVouch.Providers;

/// <summary>Thrown when a provider does not declare a capability (void, dispute, refund).</summary>
public sealed class CapabilityGapException : Exception
{
    public CapabilityGapException(string capability, string provider)
        : base($"provider '{provider}' does not declare capability '{capability}'") { }
}

/// <summary>Declared provider capabilities, read from the reviewed profile facts.</summary>
public static class ProviderCapabilityChecks
{
    public static bool SupportsRefund(ProviderProfile? profile) => FactAtLeast(profile, "refund", ProfileFactStatus.Documented);
    public static bool SupportsVoid(ProviderProfile? profile) => FactAtLeast(profile, "void", ProfileFactStatus.Documented);
    public static bool SupportsDispute(ProviderProfile? profile) => FactAtLeast(profile, "dispute", ProfileFactStatus.Documented);

    public static void RequireRefund(ProviderProfile? profile)
    {
        if (!SupportsRefund(profile)) throw new CapabilityGapException("refund", profile?.Provider ?? "unknown");
    }

    public static void RequireVoid(ProviderProfile? profile)
    {
        if (!SupportsVoid(profile)) throw new CapabilityGapException("void", profile?.Provider ?? "unknown");
    }

    public static void RequireDispute(ProviderProfile? profile)
    {
        if (!SupportsDispute(profile)) throw new CapabilityGapException("dispute", profile?.Provider ?? "unknown");
    }

    private static bool FactAtLeast(ProviderProfile? profile, string fact, ProfileFactStatus minimum)
    {
        if (profile is null) return false;
        return profile.Facts.TryGetValue(fact, out var f) && f.Status >= minimum;
    }
}

/// <summary>Result of a provider refund call. Unknown = timeout/unclear, never failure.</summary>
public sealed record RefundResult(bool Success, string? ProviderRef, bool Unknown);

/// <summary>Provider refund adapter contract. Implementations are per provider, after profile verification.</summary>
public interface IRefundAdapter
{
    Task<RefundResult> RefundAsync(Guid refundId, Guid originalOperationId, long amountMinor, string currency, CancellationToken cancellationToken = default);
}

/// <summary>Fake refund adapter for tests and the fake provider.</summary>
public sealed class FakeRefundAdapter : IRefundAdapter
{
    public bool Timeout { get; set; }
    public bool Fail { get; set; }
    public int CallCount { get; private set; }

    public Task<RefundResult> RefundAsync(Guid refundId, Guid originalOperationId, long amountMinor, string currency, CancellationToken cancellationToken = default)
    {
        CallCount++;
        if (Timeout) throw new TimeoutException("refund timeout");
        if (Fail) return Task.FromResult(new RefundResult(false, null, false));
        return Task.FromResult(new RefundResult(true, "fake-refund-" + refundId.ToString("N"), false));
    }
}
