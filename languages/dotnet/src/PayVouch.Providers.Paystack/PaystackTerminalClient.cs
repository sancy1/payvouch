using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Text.Json;

namespace PayVouch.Providers.Paystack;

/// <summary>
/// PV-XX: Paystack Terminal client — push payment requests to physical POS devices.
/// Flow (per https://paystack.com/docs/terminal/push-payment-requests/, read 2026-11-29):
///   1. POST /paymentrequest — create invoice (customer, amount, description/line_items)
///   2. GET  /terminal/{id}/presence — check online + available
///   3. POST /terminal/{id}/event — push {type:"invoice", action:"process", data:{id, reference:offline_reference}}
///   4. GET  /terminal/{id}/event/{event_id} — confirm delivery (within 48h)
///   5. Webhooks: charge.success (payment), paymentrequest.success/pending, invoice.payment_failed
/// Requires a physical terminal (Registered Business, Nigeria). No terminal = cannot live-test.
/// </summary>
public sealed class PaystackTerminalClient
{
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);
    private readonly HttpClient _http;

    public PaystackTerminalClient(PaystackOptions options, HttpClient? httpClient = null)
    {
        _http = httpClient ?? new HttpClient();
        _http.BaseAddress ??= new Uri(options.BaseUrl.TrimEnd('/') + "/");
        _http.Timeout = options.Timeout ?? TimeSpan.FromSeconds(30);
        _http.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", options.SecretKey);
    }

    /// <summary>Creates a payment request (invoice). Returns (id, offline_reference).</summary>
    public async Task<(long Id, string OfflineReference)?> CreatePaymentRequestAsync(
        string customerCode, long amountMinor, string currency, string description,
        CancellationToken ct = default)
    {
        var body = new
        {
            customer = customerCode,
            amount = amountMinor,
            currency,
            description,
        };
        using var response = await _http.PostAsJsonAsync("paymentrequest", body, JsonOptions, ct).ConfigureAwait(false);
        if (!response.IsSuccessStatusCode) return null;
        using var doc = JsonDocument.Parse(await response.Content.ReadAsStringAsync(ct).ConfigureAwait(false));
        var data = doc.RootElement.GetProperty("data");
        return (data.GetProperty("id").GetInt64(), data.GetProperty("offline_reference").GetString()!);
    }

    /// <summary>Checks terminal presence. Returns (online, available) or null on error.</summary>
    public async Task<(bool Online, bool Available)?> CheckPresenceAsync(string terminalId, CancellationToken ct = default)
    {
        using var response = await _http.GetAsync($"terminal/{Uri.EscapeDataString(terminalId)}/presence", ct).ConfigureAwait(false);
        if (!response.IsSuccessStatusCode) return null;
        using var doc = JsonDocument.Parse(await response.Content.ReadAsStringAsync(ct).ConfigureAwait(false));
        var data = doc.RootElement.GetProperty("data");
        return (data.GetProperty("online").GetBoolean(), data.GetProperty("available").GetBoolean());
    }

    /// <summary>Pushes a payment request to the terminal. Returns event id or null.</summary>
    public async Task<string?> PushToTerminalAsync(
        string terminalId, long paymentRequestId, string offlineReference, CancellationToken ct = default)
    {
        var body = new
        {
            type = "invoice",
            action = "process",
            data = new { id = paymentRequestId, reference = offlineReference },
        };
        using var response = await _http.PostAsJsonAsync($"terminal/{Uri.EscapeDataString(terminalId)}/event", body, JsonOptions, ct).ConfigureAwait(false);
        if (!response.IsSuccessStatusCode) return null;
        using var doc = JsonDocument.Parse(await response.Content.ReadAsStringAsync(ct).ConfigureAwait(false));
        return doc.RootElement.GetProperty("data").GetProperty("id").GetString();
    }

    /// <summary>Checks event delivery status. Returns delivered or null.</summary>
    public async Task<bool?> CheckEventStatusAsync(string terminalId, string eventId, CancellationToken ct = default)
    {
        using var response = await _http.GetAsync($"terminal/{Uri.EscapeDataString(terminalId)}/event/{Uri.EscapeDataString(eventId)}", ct).ConfigureAwait(false);
        if (!response.IsSuccessStatusCode) return null;
        using var doc = JsonDocument.Parse(await response.Content.ReadAsStringAsync(ct).ConfigureAwait(false));
        return doc.RootElement.GetProperty("data").GetProperty("delivered").GetBoolean();
    }
}
