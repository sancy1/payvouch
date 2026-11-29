using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using PayVouch.Core.Providers;
using MoneyAmount = PayVouch.Core.Money.Money;

namespace PayVouch.Providers.Paystack;

/// <summary>
/// Paystack adapter configuration. Secrets come from environment variables or
/// user-secrets only — never from code, files or tests.
/// </summary>
public sealed record PaystackOptions(
    string SecretKey,
    string? PublicKey,
    string BaseUrl,
    string CallbackUrl,
    string? PayerEmailFallback = null,
    TimeSpan? Timeout = null)
{
    /// <summary>Loads options from environment variables. Throws if the secret key is missing.</summary>
    public static PaystackOptions FromEnvironment()
    {
        var secret = Environment.GetEnvironmentVariable("PAYSTACK_SECRET_KEY");
        if (string.IsNullOrEmpty(secret))
            throw new InvalidOperationException("PAYSTACK_SECRET_KEY environment variable is not set.");
        return new PaystackOptions(
            SecretKey: secret,
            PublicKey: Environment.GetEnvironmentVariable("PAYSTACK_PUBLIC_KEY"),
            BaseUrl: Environment.GetEnvironmentVariable("PAYSTACK_BASE_URL") ?? "https://api.paystack.co",
            CallbackUrl: Environment.GetEnvironmentVariable("PAYSTACK_CALLBACK_URL") ?? "http://localhost:3000/payment-success",
            PayerEmailFallback: Environment.GetEnvironmentVariable("PAYSTACK_PAYER_EMAIL"));
    }
}

/// <summary>
/// Paystack adapter (test mode first). Implements the provider contract against the
/// documented Paystack API: POST /transaction/initialize, GET /transaction/verify/:reference,
/// webhook HMAC-SHA512 signature in x-paystack-signature.
/// Facts verified against conformance/provider-profiles/paystack/profile.yaml.
/// </summary>
public sealed class PaystackAdapter : IProviderAdapter
{
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);
    private static readonly TimeSpan DefaultTimeout = TimeSpan.FromSeconds(30);

    private readonly PaystackOptions _options;
    private readonly HttpClient _http;

    public PaystackAdapter(PaystackOptions options, HttpClient? httpClient = null)
    {
        _options = options ?? throw new ArgumentNullException(nameof(options));
        _http = httpClient ?? new HttpClient();
        _http.BaseAddress ??= new Uri(options.BaseUrl.TrimEnd('/') + "/");
        _http.Timeout = options.Timeout ?? DefaultTimeout;
        _http.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", options.SecretKey);
    }

    public string ProviderId => "paystack";

    public ProviderCapabilities Capabilities { get; } = new(Initiate: true, StatusQuery: true, WebhookVerification: true);

    /// <summary>
    /// Initializes a transaction. Returns the Paystack authorization URL as a redirect
    /// NextAction. ProviderRef is the transaction reference (unique per integration).
    /// </summary>
    public async Task<InitiateResult> InitiateAsync(InitiateRequest request, CancellationToken cancellationToken = default)
    {
        // Reference charset per profile: -, ., = and alphanumeric.
        if (!IsValidReference(request.ProviderRequestRef))
            return InitiateResult.Fail(new ProviderError(ProviderErrorKind.InvalidRequest, "invalid_reference",
                "ProviderRequestRef must match Paystack reference rules (alphanumeric, -, ., =)."));

        var email = ResolvePayerEmail(request.PayerRef);
        if (email is null)
            return InitiateResult.Fail(new ProviderError(ProviderErrorKind.InvalidRequest, "missing_payer_email",
                "Paystack initialize requires a payer email; PayerRef is not an email and no fallback is configured."));

        var payload = new
        {
            email,
            amount = request.Amount.MinorUnits, // Paystack expects kobo = minor units for NGN
            currency = request.Amount.Currency.Code,
            reference = request.ProviderRequestRef,
            callback_url = _options.CallbackUrl,
        };

        try
        {
            using var response = await _http.PostAsJsonAsync("transaction/initialize", payload, JsonOptions, cancellationToken)
                .ConfigureAwait(false);
            var body = await response.Content.ReadAsStringAsync(cancellationToken).ConfigureAwait(false);

            if (!response.IsSuccessStatusCode)
                return InitiateResult.Fail(MapHttpError(response.StatusCode, body));

            using var doc = JsonDocument.Parse(body);
            var root = doc.RootElement;
            if (!root.TryGetProperty("status", out var statusEl) || statusEl.ValueKind != JsonValueKind.True)
            {
                var message = root.TryGetProperty("message", out var m) ? m.GetString() ?? "initialize failed" : "initialize failed";
                return InitiateResult.Fail(ProviderError.FromProviderCode(null, message));
            }

            var data = root.GetProperty("data");
            var authorizationUrl = data.GetProperty("authorization_url").GetString();
            var reference = data.TryGetProperty("reference", out var r) ? r.GetString() : request.ProviderRequestRef;

            var nextAction = authorizationUrl is not null
                ? new NextAction("redirect", authorizationUrl, request.ExpiresAt ?? DateTimeOffset.UtcNow.AddMinutes(30))
                : null;

            return InitiateResult.Ok(reference, nextAction);
        }
        catch (TaskCanceledException ex) when (!cancellationToken.IsCancellationRequested)
        {
            // Timeout: the provider may have accepted. This is Unknown, never failure.
            return new InitiateResult(false, null, new ProviderError(ProviderErrorKind.Timeout, null, ex.Message));
        }
        catch (HttpRequestException ex)
        {
            return new InitiateResult(false, null, new ProviderError(ProviderErrorKind.ProviderUnavailable, null, ex.Message));
        }
    }

    /// <summary>
    /// Verifies a transaction by reference. Maps Paystack status to the shared taxonomy:
    /// success→accepted, failed→rejected, not-found→not_found, everything else→unknown.
    /// </summary>
    public async Task<StatusResult> QueryStatusAsync(string providerRequestRef, CancellationToken cancellationToken = default)
    {
        try
        {
            using var response = await _http.GetAsync($"transaction/verify/{Uri.EscapeDataString(providerRequestRef)}", cancellationToken)
                .ConfigureAwait(false);
            var body = await response.Content.ReadAsStringAsync(cancellationToken).ConfigureAwait(false);

            if (response.StatusCode == System.Net.HttpStatusCode.NotFound)
                return new StatusResult("not_found", null, new ProviderError(ProviderErrorKind.NotFound, "not_found", "Transaction not found."));

            if (!response.IsSuccessStatusCode)
            {
                var error = MapHttpError(response.StatusCode, body);
                return error.Kind == ProviderErrorKind.NotFound
                    ? new StatusResult("not_found", null, error)
                    : new StatusResult("unknown", null, error);
            }

            using var doc = JsonDocument.Parse(body);
            var root = doc.RootElement;
            if (!root.TryGetProperty("status", out var statusEl) || statusEl.ValueKind != JsonValueKind.True)
            {
                var message = root.TryGetProperty("message", out var m) ? m.GetString() ?? "verify failed" : "verify failed";
                if (message.Contains("not found", StringComparison.OrdinalIgnoreCase) ||
                    message.Contains("does not exist", StringComparison.OrdinalIgnoreCase))
                    return new StatusResult("not_found", null, new ProviderError(ProviderErrorKind.NotFound, "not_found", message));
                return new StatusResult("unknown", null, ProviderError.FromProviderCode(null, message));
            }

            var data = root.GetProperty("data");
            var txStatus = data.TryGetProperty("status", out var s) ? s.GetString() : null;
            var amount = data.TryGetProperty("amount", out var a) && a.TryGetInt64(out var amt) ? amt : (long?)null;
            var currency = data.TryGetProperty("currency", out var c) ? c.GetString() : null;

            return txStatus switch
            {
                "success" => new StatusResult("accepted", providerRequestRef, null, amount, currency),
                "failed" => new StatusResult("rejected", null, new ProviderError(ProviderErrorKind.Rejected, "failed", "Transaction failed."), amount, currency),
                // Sandbox-verified 2026-11-29: an initialized-but-unpaid transaction reports
                // "abandoned" while the checkout may still be payable. Not conclusive -> unknown.
                _ => new StatusResult("unknown", null, new ProviderError(ProviderErrorKind.Unknown, txStatus, $"Transaction status '{txStatus}' is inconclusive."), amount, currency),
            };
        }
        catch (TaskCanceledException ex) when (!cancellationToken.IsCancellationRequested)
        {
            return new StatusResult("unknown", null, new ProviderError(ProviderErrorKind.Timeout, null, ex.Message));
        }
        catch (HttpRequestException ex)
        {
            return new StatusResult("unknown", null, new ProviderError(ProviderErrorKind.ProviderUnavailable, null, ex.Message));
        }
    }

    /// <summary>
    /// Verifies a webhook on raw bytes before parsing. Paystack signs the raw body with
    /// HMAC-SHA512 using the secret key; signature is in x-paystack-signature (hex).
    /// </summary>
    public Task<WebhookVerification> VerifyWebhookAsync(ReadOnlyMemory<byte> rawBody, IReadOnlyDictionary<string, string> headers, CancellationToken cancellationToken = default)
    {
        var signature = headers.TryGetValue("x-paystack-signature", out var sig) ? sig : null;
        if (signature is null)
            return Task.FromResult(WebhookVerification.Fail(new ProviderError(ProviderErrorKind.Authentication, "missing_signature", "x-paystack-signature header missing.")));

        var computed = Convert.ToHexString(HMACSHA512.HashData(
            Encoding.UTF8.GetBytes(_options.SecretKey), rawBody.Span)).ToLowerInvariant();

        // Constant-time comparison.
        var computedBytes = Encoding.ASCII.GetBytes(computed);
        var providedBytes = Encoding.ASCII.GetBytes(signature.ToLowerInvariant());
        if (computedBytes.Length != providedBytes.Length || !CryptographicOperations.FixedTimeEquals(computedBytes, providedBytes))
            return Task.FromResult(WebhookVerification.Fail(new ProviderError(ProviderErrorKind.Authentication, "invalid_signature", "Webhook signature mismatch.")));

        // Signature valid: now safe to parse event type.
        string? eventType = null;
        try
        {
            using var doc = JsonDocument.Parse(rawBody);
            if (doc.RootElement.TryGetProperty("event", out var e))
                eventType = e.GetString();
        }
        catch (JsonException)
        {
            // Valid signature but unparseable body: still verified, event type unknown.
        }

        return Task.FromResult(WebhookVerification.Ok(eventType));
    }

    private string? ResolvePayerEmail(string payerRef)
    {
        if (payerRef.Contains('@')) return payerRef;
        return _options.PayerEmailFallback;
    }

    private static bool IsValidReference(string reference)
    {
        if (string.IsNullOrEmpty(reference) || reference.Length > 100) return false;
        foreach (var c in reference)
        {
            if (!(char.IsLetterOrDigit(c) || c is '-' or '.' or '=')) return false;
        }
        return true;
    }

    private static ProviderError MapHttpError(System.Net.HttpStatusCode statusCode, string body)
    {
        string? providerCode = null;
        string message = $"HTTP {(int)statusCode}";
        try
        {
            using var doc = JsonDocument.Parse(body);
            if (doc.RootElement.TryGetProperty("message", out var m)) message = m.GetString() ?? message;
            if (doc.RootElement.TryGetProperty("code", out var c)) providerCode = c.GetString();
        }
        catch (JsonException) { /* keep default message */ }

        // Paystack returns HTTP 400 with code "transaction_not_found" for unknown references.
        if (providerCode?.Contains("not_found", StringComparison.OrdinalIgnoreCase) == true)
            return new ProviderError(ProviderErrorKind.NotFound, providerCode, message);

        return statusCode switch
        {
            System.Net.HttpStatusCode.Unauthorized or System.Net.HttpStatusCode.Forbidden =>
                new ProviderError(ProviderErrorKind.Authentication, providerCode, message),
            System.Net.HttpStatusCode.TooManyRequests =>
                new ProviderError(ProviderErrorKind.RateLimited, providerCode, message),
            System.Net.HttpStatusCode.BadRequest =>
                new ProviderError(ProviderErrorKind.InvalidRequest, providerCode, message),
            System.Net.HttpStatusCode.NotFound =>
                new ProviderError(ProviderErrorKind.NotFound, providerCode, message),
            >= System.Net.HttpStatusCode.InternalServerError =>
                new ProviderError(ProviderErrorKind.ProviderUnavailable, providerCode, message),
            _ => ProviderError.FromProviderCode(providerCode, message),
        };
    }
}
