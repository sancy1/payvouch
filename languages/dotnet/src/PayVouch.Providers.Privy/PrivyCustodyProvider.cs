using System.Net.Http.Headers;
using System.Text;
using System.Text.Json;
using PayVouch.Core.Custody;

namespace PayVouch.Providers.Privy;

/// <summary>Privy connection options loaded from environment variables.</summary>
public sealed record PrivyOptions(string AppId, string AppSecret, string WalletId, string BaseUrl = "https://api.privy.io")
{
    public static PrivyOptions? FromEnvironment()
    {
        var appId = Environment.GetEnvironmentVariable("PRIVY_APP_ID");
        var appSecret = Environment.GetEnvironmentVariable("PRIVY_APP_SECRET");
        var walletId = Environment.GetEnvironmentVariable("PRIVY_WALLET_ID");
        if (string.IsNullOrEmpty(appId) || string.IsNullOrEmpty(appSecret) || string.IsNullOrEmpty(walletId))
            return null;
        return new PrivyOptions(appId, appSecret, walletId);
    }
}

/// <summary>
/// PV-51: Privy custody provider adapter (development/sandbox per ADR-016).
/// Uses the Privy REST API directly (no official C# SDK). Auth: HTTP Basic app_id:app_secret
/// plus privy-app-id header. Signs Ethereum transactions via eth_signTransaction.
/// The library never holds private keys; Privy holds the key material.
/// </summary>
public sealed class PrivyCustodyProvider : ICustodyProvider
{
    private readonly PrivyOptions _options;
    private readonly HttpClient _http;
    private readonly IReadOnlyList<PrivyAuthorizationSigner>? _signers;

    public PrivyCustodyProvider(PrivyOptions options, HttpClient? http = null,
        IReadOnlyList<PrivyAuthorizationSigner>? authorizationSigners = null)
    {
        _options = options;
        _http = http ?? new HttpClient { Timeout = TimeSpan.FromSeconds(30) };
        _signers = authorizationSigners;
    }

    /// <summary>
    /// Signs a payload. Payload must be a JSON Ethereum transaction object:
    /// {"to":"0x...","value":"0x...","chain_id":1,"data":"0x...","gas_limit":"0x...","nonce":0,
    ///  "max_fee_per_gas":"0x...","max_priority_fee_per_gas":"0x..."}
    /// Returns the signed transaction (RLP hex) as the signature.
    /// </summary>
    public async Task<SigningResponse> SignAsync(SigningRequest request, CancellationToken ct = default)
    {
        JsonElement transaction;
        try
        {
            using var doc = JsonDocument.Parse(request.Payload);
            transaction = doc.RootElement.Clone();
        }
        catch (JsonException ex)
        {
            return new SigningResponse(false, null, $"invalid_payload_json: {ex.Message}");
        }

        var body = JsonSerializer.Serialize(new
        {
            method = "eth_signTransaction",
            @params = new { transaction },
        });

        var url = $"{_options.BaseUrl}/v1/wallets/{_options.WalletId}/rpc";
        using var httpRequest = new HttpRequestMessage(HttpMethod.Post, url)
        {
            Content = new StringContent(body, Encoding.UTF8),
        };
        httpRequest.Content.Headers.ContentType = new MediaTypeHeaderValue("application/json");
        var basic = Convert.ToBase64String(Encoding.UTF8.GetBytes($"{_options.AppId}:{_options.AppSecret}"));
        httpRequest.Headers.Authorization = new AuthenticationHeaderValue("Basic", basic);
        httpRequest.Headers.Add("privy-app-id", _options.AppId);

        // PV-51: quorum/owner authorization signatures (required when wallet owner is a key quorum).
        if (_signers is { Count: > 0 })
        {
            using var bodyDoc = JsonDocument.Parse(body);
            var signatures = _signers
                .Select(s => s.Sign("POST", url, bodyDoc.RootElement, _options.AppId))
                .ToArray();
            httpRequest.Headers.Add("privy-authorization-signature", string.Join(",", signatures));
        }

        HttpResponseMessage response;
        try
        {
            response = await _http.SendAsync(httpRequest, ct).ConfigureAwait(false);
        }
        catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
        {
            // Transport failure: outcome is UNKNOWN, not failure. Caller must not treat as rejected.
            return new SigningResponse(false, null, $"transport_error: {ex.GetType().Name}");
        }

        var responseBody = await response.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
        if (!response.IsSuccessStatusCode)
            return new SigningResponse(false, null, $"http_{(int)response.StatusCode}: {Truncate(responseBody)}");

        try
        {
            using var doc = JsonDocument.Parse(responseBody);
            var root = doc.RootElement;
            if (root.TryGetProperty("data", out var data) &&
                data.TryGetProperty("signed_transaction", out var signed))
            {
                return new SigningResponse(true, signed.GetString(), null);
            }
            return new SigningResponse(false, null, $"unexpected_response: {Truncate(responseBody)}");
        }
        catch (JsonException ex)
        {
            return new SigningResponse(false, null, $"invalid_response_json: {ex.Message}");
        }
    }

    private static string Truncate(string s) => s.Length <= 300 ? s : s[..300];
}
