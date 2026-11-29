using System.Net.Http;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using PayVouch.Core.Providers;
using PayVouch.Core.Security;

namespace PayVouch.Providers;

/// <summary>
/// Second provider adapter (P3.3-S2). FAKE provider, labelled as such.
/// Proves the core is provider-neutral: same contract, different webhook scheme
/// (x-fake2-signature, HMAC-SHA256) and different endpoint paths (/v2/*).
/// Separate credentials per provider (webhook secret name differs).
/// </summary>
public sealed class FakeProviderAdapter : IProviderAdapter, IDisposable
{
    private readonly HttpClient _http;
    private readonly ISecretSource _secrets;
    private readonly string _webhookSecretName;

    public FakeProviderAdapter(string baseUrl, ISecretSource secrets, string webhookSecretName = "fake2-webhook-secret",
        TimeSpan? timeout = null)
    {
        var handler = new HttpClientHandler { AllowAutoRedirect = false, UseCookies = false };
        _http = new HttpClient(handler) { BaseAddress = new Uri(baseUrl.TrimEnd('/') + "/"), Timeout = timeout ?? TimeSpan.FromSeconds(10) };
        _secrets = secrets;
        _webhookSecretName = webhookSecretName;
    }

    public string ProviderId => "fake2";

    public ProviderCapabilities Capabilities { get; } = new(Initiate: true, StatusQuery: true, WebhookVerification: true);

    public async Task<InitiateResult> InitiateAsync(InitiateRequest request, CancellationToken cancellationToken = default)
    {
        try
        {
            var payload = new
            {
                op_ref = request.ProviderRequestRef,
                amount = request.Amount.MinorUnits,
                currency = request.Amount.Currency.Code,
                payer_ref = request.PayerRef,
                payee_ref = request.PayeeRef,
                purpose = request.Purpose,
                methods = request.Methods,
                expires_at = request.ExpiresAt,
            };
            using var response = await _http.PostAsJsonAsync("v2/initiate", payload, cancellationToken).ConfigureAwait(false);
            var json = await response.Content.ReadAsStringAsync(cancellationToken).ConfigureAwait(false);
            return MapInitiate(json);
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or JsonException)
        {
            return new InitiateResult(false, null, new ProviderError(ProviderErrorKind.Timeout, null, ex.Message));
        }
    }

    public async Task<StatusResult> QueryStatusAsync(string providerRequestRef, CancellationToken cancellationToken = default)
    {
        try
        {
            using var response = await _http.GetAsync($"v2/status/{Uri.EscapeDataString(providerRequestRef)}", cancellationToken).ConfigureAwait(false);
            var json = await response.Content.ReadAsStringAsync(cancellationToken).ConfigureAwait(false);
            return MapStatus(json);
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or JsonException)
        {
            return new StatusResult("unknown", null, new ProviderError(ProviderErrorKind.Timeout, null, ex.Message));
        }
    }

    public async Task<WebhookVerification> VerifyWebhookAsync(ReadOnlyMemory<byte> rawBody, IReadOnlyDictionary<string, string> headers, CancellationToken cancellationToken = default)
    {
        // Different scheme: x-fake2-signature header, HMAC-SHA256.
        if (!headers.TryGetValue("x-fake2-signature", out var provided))
            return WebhookVerification.Fail(new ProviderError(ProviderErrorKind.Authentication, null, "missing signature header"));
        var secret = await _secrets.GetAsync(_webhookSecretName, cancellationToken).ConfigureAwait(false);
        var expected = Convert.ToHexString(HMACSHA256.HashData(Encoding.UTF8.GetBytes(secret.Reveal()), rawBody.Span)).ToLowerInvariant();
        var ok = string.Equals(provided, expected, StringComparison.OrdinalIgnoreCase);
        return ok ? WebhookVerification.Ok(null) : WebhookVerification.Fail(new ProviderError(ProviderErrorKind.Authentication, null, "signature mismatch"));
    }

    public async Task<StatusResult> HandleReturnAsync(string providerRequestRef, CancellationToken cancellationToken = default) =>
        await QueryStatusAsync(providerRequestRef, cancellationToken).ConfigureAwait(false);

    public static InitiateResult MapInitiate(string json)
    {
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;
        var ok = root.TryGetProperty("ok", out var a) && a.GetBoolean();
        if (!ok)
        {
            var code = root.TryGetProperty("error_code", out var e) && e.TryGetProperty("code", out var c) ? c.GetString() : null;
            var message = root.TryGetProperty("error_code", out var e2) && e2.TryGetProperty("message", out var m) ? m.GetString() ?? "provider rejected" : "provider rejected";
            return InitiateResult.Fail(ProviderError.FromProviderCode(code, message));
        }
        var providerRef = root.TryGetProperty("ref", out var pr) ? pr.GetString() : null;
        NextAction? nextAction = null;
        if (root.TryGetProperty("next", out var na) && na.TryGetProperty("type", out var kind) && kind.GetString() == "redirect")
        {
            var url = na.GetProperty("url").GetString()!;
            var expires = na.TryGetProperty("expires", out var ex) && DateTimeOffset.TryParse(ex.GetString(), out var dt) ? dt : DateTimeOffset.UtcNow.AddMinutes(10);
            nextAction = new NextAction("redirect", url, expires);
        }
        return InitiateResult.Ok(providerRef, nextAction);
    }

    public static StatusResult MapStatus(string json)
    {
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;
        var status = root.TryGetProperty("state", out var s) ? s.GetString() ?? "unknown" : "unknown";
        var providerRef = root.TryGetProperty("ref", out var pr) ? pr.GetString() : null;
        long? amount = root.TryGetProperty("amount", out var am) && am.TryGetInt64(out var v) ? v : null;
        var currency = root.TryGetProperty("currency", out var c) ? c.GetString() : null;
        return new StatusResult(status, providerRef, null, amount, currency);
    }

    public void Dispose() => _http.Dispose();
}
