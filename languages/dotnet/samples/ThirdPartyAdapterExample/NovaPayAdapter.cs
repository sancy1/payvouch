using System.Security.Cryptography;
using System.Text;
using PayVouch.Core.Money;
using PayVouch.Core.Providers;
using MoneyAmount = PayVouch.Core.Money.Money;

namespace ThirdPartyAdapterExample;

/// <summary>
/// Reference third-party adapter for the fictional "NovaPay" gateway.
/// Demonstrates the PayVouch extensibility contract: a new provider is added
/// entirely in its own package — PayVouch.Core is never modified.
///
/// This is a SIMULATED adapter: it models NovaPay's API surface (charge, status,
/// HMAC webhook) without any network calls, so the conformance suite can run
/// without credentials. A real adapter replaces the simulated transport with
/// HttpClient calls to the provider's API.
/// </summary>
public sealed class NovaPayAdapter : IProviderAdapter
{
    private readonly string _webhookSecret;

    /// <param name="webhookSecret">Merchant-supplied NovaPay webhook signing secret.</param>
    public NovaPayAdapter(string webhookSecret)
    {
        if (string.IsNullOrEmpty(webhookSecret))
            throw new ArgumentException("Webhook secret required.", nameof(webhookSecret));
        _webhookSecret = webhookSecret;
    }

    public string ProviderId => "novapay";

    // NovaPay supports charge + status + webhooks only. No capture/refund/void —
    // the default interface methods throw NotSupportedException before any call.
    public ProviderCapabilities Capabilities { get; } = new(
        Initiate: true, StatusQuery: true, WebhookVerification: true);

    public Task<InitiateResult> InitiateAsync(InitiateRequest request, CancellationToken cancellationToken = default)
    {
        // Simulated: a real adapter POSTs to NovaPay /v1/charges with the merchant's
        // secret key (injected via constructor/options, never stored by PayVouch).
        // On timeout/lost response it MUST return Fail(ProviderErrorKind.Timeout/Unknown)
        // — never retry, never guess.
        var providerRef = "np_" + Convert.ToHexString(
            SHA256.HashData(Encoding.UTF8.GetBytes(request.ProviderRequestRef)))[..16].ToLowerInvariant();
        return Task.FromResult(InitiateResult.Ok(providerRef));
    }

    public Task<StatusResult> QueryStatusAsync(string providerRequestRef, CancellationToken cancellationToken = default)
    {
        // Simulated status lookup. A real adapter GETs /v1/charges/{ref}.
        // "not_found" is only returned when the provider profile says it is conclusive.
        return Task.FromResult(new StatusResult("accepted", providerRequestRef, null));
    }

    public Task<WebhookVerification> VerifyWebhookAsync(
        ReadOnlyMemory<byte> rawBody, IReadOnlyDictionary<string, string> headers,
        CancellationToken cancellationToken = default)
    {
        // HMAC-SHA256 over raw bytes, constant-time compare — same rule as every adapter.
        if (!headers.TryGetValue("x-novapay-signature", out var signature) || string.IsNullOrEmpty(signature))
            return Task.FromResult(WebhookVerification.Fail(
                new ProviderError(ProviderErrorKind.Authentication, "missing_signature", "No signature header.")));

        var key = Encoding.UTF8.GetBytes(_webhookSecret);
        var computed = Convert.ToHexString(HMACSHA256.HashData(key, rawBody.Span)).ToLowerInvariant();
        var computedBytes = Encoding.ASCII.GetBytes(computed);
        var providedBytes = Encoding.ASCII.GetBytes(signature.ToLowerInvariant());

        var valid = computedBytes.Length == providedBytes.Length
            && CryptographicOperations.FixedTimeEquals(computedBytes, providedBytes);

        return Task.FromResult(valid
            ? WebhookVerification.Ok("charge.completed")
            : WebhookVerification.Fail(
                new ProviderError(ProviderErrorKind.Authentication, "bad_signature", "Signature mismatch.")));
    }
}
