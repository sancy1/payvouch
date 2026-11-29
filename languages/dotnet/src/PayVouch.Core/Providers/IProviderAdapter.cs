using System;
using System.Threading;
using System.Threading.Tasks;
using MoneyAmount = PayVouch.Core.Money.Money;

namespace PayVouch.Core.Providers;

/// <summary>One logical initiate request to a provider. No provider types in the core.</summary>
public sealed record InitiateRequest(
    string ProviderRequestRef,
    MoneyAmount Amount,
    string PayerRef,
    string PayeeRef,
    string Purpose,
    IReadOnlyList<string> Methods,
    DateTimeOffset? ExpiresAt);

/// <summary>A typed 'next action' for the customer (minimum PV-24 slice: redirect with expiry).</summary>
public sealed record NextAction(string Kind, string Url, DateTimeOffset ExpiresAt);

public sealed record InitiateResult(bool Accepted, string? ProviderRef, ProviderError? Error, NextAction? NextAction = null)
{
    public static InitiateResult Ok(string? providerRef, NextAction? nextAction = null) => new(true, providerRef, null, nextAction);
    public static InitiateResult Fail(ProviderError error) => new(false, null, error);
}

/// <summary>Status query result. Status is one of: accepted, rejected, not_found, unknown.</summary>
public sealed record StatusResult(string Status, string? ProviderRef, ProviderError? Error, long? AmountMinor = null, string? Currency = null);

public sealed record WebhookVerification(bool Verified, string? EventType, ProviderError? Error)
{
    public static WebhookVerification Ok(string? eventType) => new(true, eventType, null);
    public static WebhookVerification Fail(ProviderError error) => new(false, null, error);
}

public sealed record OperationResult(bool Success, ProviderError? Error)
{
    public static OperationResult Ok() => new(true, null);
    public static OperationResult Fail(ProviderError error) => new(false, error);
}

/// <summary>
/// The one provider contract. Capture, refund, authorize and void are declared but not
/// implemented in Phase 1: the default interface methods throw before any network call.
/// </summary>
public interface IProviderAdapter
{
    string ProviderId { get; }
    ProviderCapabilities Capabilities { get; }

    Task<InitiateResult> InitiateAsync(InitiateRequest request, CancellationToken cancellationToken = default);

    Task<StatusResult> QueryStatusAsync(string providerRequestRef, CancellationToken cancellationToken = default);

    /// <summary>Verifies a webhook on raw bytes before parsing. Headers are the raw header values.</summary>
    Task<WebhookVerification> VerifyWebhookAsync(ReadOnlyMemory<byte> rawBody, IReadOnlyDictionary<string, string> headers, CancellationToken cancellationToken = default);

    Task<OperationResult> CaptureAsync(string providerRef, MoneyAmount amount, CancellationToken cancellationToken = default) =>
        throw new global::System.NotSupportedException($"{ProviderId} does not support capture in this phase.");

    Task<OperationResult> RefundAsync(string providerRef, MoneyAmount amount, CancellationToken cancellationToken = default) =>
        throw new global::System.NotSupportedException($"{ProviderId} does not support refund in this phase.");

    Task<OperationResult> AuthorizeAsync(InitiateRequest request, CancellationToken cancellationToken = default) =>
        throw new global::System.NotSupportedException($"{ProviderId} does not support authorize in this phase.");

    Task<OperationResult> VoidAsync(string providerRef, CancellationToken cancellationToken = default) =>
        throw new global::System.NotSupportedException($"{ProviderId} does not support void in this phase.");
}
