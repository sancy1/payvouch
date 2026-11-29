using System.Net.Http;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using PayVouch.Core.Providers;
using PayVouch.Core.Security;

namespace PayVouch.Providers;

/// <summary>
/// Reference IProviderAdapter over HTTP. No retries, no redirects for writes, per-call deadline.
/// Secrets come only through ISecretSource. Labelled reference implementation; real providers
/// need their own reviewed profile before being enabled.
/// </summary>
public sealed class ReferenceProviderAdapter : IProviderAdapter, IDisposable
{
    private readonly HttpClient _http;
    private readonly ISecretSource _secrets;
    private readonly string _webhookSecretName;

    public ReferenceProviderAdapter(string baseUrl, ISecretSource secrets, string webhookSecretName = "webhook-secret",
        TimeSpan? timeout = null)
    {
        // No retry, no redirect for writes.
        var handler = new HttpClientHandler { AllowAutoRedirect = false, UseCookies = false };
        _http = new HttpClient(handler) { BaseAddress = new Uri(baseUrl.TrimEnd('/') + "/"), Timeout = timeout ?? TimeSpan.FromSeconds(10) };
        _secrets = secrets;
        _webhookSecretName = webhookSecretName;
    }

    public string ProviderId => "reference";

    public ProviderCapabilities Capabilities { get; } = new(Initiate: true, StatusQuery: true, WebhookVerification: true);

    public async Task<InitiateResult> InitiateAsync(InitiateRequest request, CancellationToken cancellationToken = default)
    {
        try
        {
            var payload = new
            {
                reference = request.ProviderRequestRef,
                amountMinor = request.Amount.MinorUnits,
                currency = request.Amount.Currency.Code,
                payer = request.PayerRef,
                payee = request.PayeeRef,
                purpose = request.Purpose,
                methods = request.Methods,
                expiresAt = request.ExpiresAt,
            };
            using var response = await _http.PostAsJsonAsync("initiate", payload, cancellationToken).ConfigureAwait(false);
            var json = await response.Content.ReadAsStringAsync(cancellationToken).ConfigureAwait(false);
            return MapInitiate(json);
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException or JsonException)
        {
            // Timeout, lost connection or unclear answer: Unknown, never failure.
            return new InitiateResult(false, null, new ProviderError(ProviderErrorKind.Timeout, null, ex.Message));
        }
    }

    public async Task<StatusResult> QueryStatusAsync(string providerRequestRef, CancellationToken cancellationToken = default)
    {
        try
        {
            using var response = await _http.GetAsync($"status/{Uri.EscapeDataString(providerRequestRef)}", cancellationToken).ConfigureAwait(false);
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
        if (!headers.TryGetValue("x-fake-signature", out var provided))
            return WebhookVerification.Fail(new ProviderError(ProviderErrorKind.Authentication, null, "missing signature header"));
        var secret = await _secrets.GetAsync(_webhookSecretName, cancellationToken).ConfigureAwait(false);
        var expected = Convert.ToHexString(HMACSHA256.HashData(Encoding.UTF8.GetBytes(secret.Reveal()), rawBody.Span)).ToLowerInvariant();
        var ok = string.Equals(provided, expected, StringComparison.OrdinalIgnoreCase);
        return ok ? WebhookVerification.Ok(null) : WebhookVerification.Fail(new ProviderError(ProviderErrorKind.Authentication, null, "signature mismatch"));
    }

    /// <summary>Return endpoint: ignores result parameters and verifies server-side.</summary>
    public async Task<StatusResult> HandleReturnAsync(string providerRequestRef, CancellationToken cancellationToken = default) =>
        await QueryStatusAsync(providerRequestRef, cancellationToken).ConfigureAwait(false);

    public static InitiateResult MapInitiate(string json)
    {
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;
        var accepted = root.TryGetProperty("accepted", out var a) && a.GetBoolean();
        if (!accepted)
        {
            var code = root.TryGetProperty("error", out var e) && e.TryGetProperty("code", out var c) ? c.GetString() : null;
            var message = root.TryGetProperty("error", out var e2) && e2.TryGetProperty("message", out var m) ? m.GetString() ?? "provider rejected" : "provider rejected";
            return InitiateResult.Fail(ProviderError.FromProviderCode(code, message));
        }
        var providerRef = root.TryGetProperty("providerRef", out var pr) ? pr.GetString() : null;
        NextAction? nextAction = null;
        if (root.TryGetProperty("nextAction", out var na) && na.TryGetProperty("kind", out var kind) && kind.GetString() == "redirect")
        {
            var url = na.GetProperty("url").GetString()!;
            var expires = na.TryGetProperty("expiresAt", out var ex) && DateTimeOffset.TryParse(ex.GetString(), out var dt) ? dt : DateTimeOffset.UtcNow.AddMinutes(10);
            nextAction = new NextAction("redirect", url, expires);
        }
        return InitiateResult.Ok(providerRef, nextAction);
    }

    public void Dispose() => _http.Dispose();

    public static StatusResult MapStatus(string json)
    {
        using var doc = JsonDocument.Parse(json);
        var root = doc.RootElement;
        var status = root.TryGetProperty("status", out var s) ? s.GetString() ?? "unknown" : "unknown";
        var providerRef = root.TryGetProperty("providerRef", out var pr) ? pr.GetString() : null;
        long? amount = root.TryGetProperty("amountMinor", out var am) && am.TryGetInt64(out var v) ? v : null;
        var currency = root.TryGetProperty("currency", out var c) ? c.GetString() : null;
        return new StatusResult(status, providerRef, null, amount, currency);
    }
}
