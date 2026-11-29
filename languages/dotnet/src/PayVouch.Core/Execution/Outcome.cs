using PayVouch.Core.Providers;

namespace PayVouch.Core.Execution;

public enum OutcomeKind { Succeeded, Rejected, Unknown }

/// <summary>
/// Typed outcome of a provider call. Unknown is its own type: it has no retry operation.
/// A timeout, lost connection or unclear answer is Unknown, never failure.
/// </summary>
public sealed record Outcome(OutcomeKind Kind, string? ProviderRef, ProviderError? Error, NextAction? NextAction = null)
{
    public static Outcome Succeeded(string? providerRef, NextAction? nextAction = null) => new(OutcomeKind.Succeeded, providerRef, null, nextAction);
    public static Outcome Rejected(ProviderError error) => new(OutcomeKind.Rejected, null, error);
    public static Outcome Unknown(ProviderError? error = null) =>
        new(OutcomeKind.Unknown, null, error ?? new ProviderError(ProviderErrorKind.Unknown, null, "outcome unclear"));
}
