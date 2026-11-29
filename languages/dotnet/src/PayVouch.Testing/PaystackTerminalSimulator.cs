using System.Net;
using System.Text;
using System.Text.Json;

namespace PayVouch.Testing;

/// <summary>
/// Simulates the Paystack Terminal API for development and contract tests — NO hardware needed.
/// Emulates: POST /paymentrequest, GET /terminal/{id}/presence, POST /terminal/{id}/event,
/// GET /terminal/{id}/event/{eventId}. A "customer" completes the payment after a configurable
/// delay (default 2s) or when CompletePayment() is called manually.
/// Labelled fake/simulator — never represents a real Paystack terminal.
/// Spec: https://paystack.com/docs/terminal/push-payment-requests/ (read 2026-11-29)
/// </summary>
public sealed class PaystackTerminalSimulator : IDisposable
{
    private readonly HttpListener _listener = new();
    private readonly CancellationTokenSource _stop = new();
    private readonly object _gate = new();
    private readonly Dictionary<long, PaymentRequest> _requests = new();
    private readonly Dictionary<string, TerminalEvent> _events = new(StringComparer.Ordinal);
    private Task? _loop;
    private long _nextId = 1000;

    public PaystackTerminalSimulator(string terminalId = "TERM_SIM_001", TimeSpan? paymentDelay = null)
    {
        TerminalId = terminalId;
        PaymentDelay = paymentDelay ?? TimeSpan.FromSeconds(2);
        Port = FindFreePort();
        _listener.Prefixes.Add($"http://127.0.0.1:{Port}/");
    }

    public int Port { get; }
    public string BaseUrl => $"http://127.0.0.1:{Port}";
    public string TerminalId { get; }
    public TimeSpan PaymentDelay { get; set; }
    public bool TerminalOnline { get; set; } = true;
    public bool TerminalAvailable { get; set; } = true;

    public void Start()
    {
        _listener.Start();
        _loop = Task.Run(AcceptLoopAsync);
    }

    /// <summary>Manually completes the oldest pending payment request (simulates customer tap).</summary>
    public bool CompletePayment()
    {
        lock (_gate)
        {
            var pending = _requests.Values.FirstOrDefault(r => r.Status == "pending");
            if (pending is null) return false;
            pending.Status = "success";
            pending.Paid = true;
            return true;
        }
    }

    /// <summary>Fails the oldest pending payment request.</summary>
    public bool FailPayment()
    {
        lock (_gate)
        {
            var pending = _requests.Values.FirstOrDefault(r => r.Status == "pending");
            if (pending is null) return false;
            pending.Status = "failed";
            return true;
        }
    }

    private async Task AcceptLoopAsync()
    {
        while (!_stop.IsCancellationRequested)
        {
            HttpListenerContext context;
            try { context = await _listener.GetContextAsync().ConfigureAwait(false); }
            catch (Exception) { break; }
            _ = Task.Run(() => HandleAsync(context), _stop.Token);
        }
    }

    private async Task HandleAsync(HttpListenerContext context)
    {
        try
        {
            var path = context.Request.Url?.AbsolutePath ?? "";
            var method = context.Request.HttpMethod;

            if (method == "POST" && path == "/paymentrequest")
                await HandleCreatePaymentRequestAsync(context).ConfigureAwait(false);
            else if (method == "GET" && path == $"/terminal/{TerminalId}/presence")
                await HandlePresenceAsync(context).ConfigureAwait(false);
            else if (method == "POST" && path == $"/terminal/{TerminalId}/event")
                await HandlePushEventAsync(context).ConfigureAwait(false);
            else if (method == "GET" && path.StartsWith($"/terminal/{TerminalId}/event/", StringComparison.Ordinal))
                await HandleEventStatusAsync(context, path[$"/terminal/{TerminalId}/event/".Length..]).ConfigureAwait(false);
            else
                await WriteJsonAsync(context, HttpStatusCode.NotFound, """{"status":false,"message":"not found"}""").ConfigureAwait(false);
        }
        catch (Exception)
        {
            try { context.Response.StatusCode = 500; } catch { }
        }
    }

    private async Task HandleCreatePaymentRequestAsync(HttpListenerContext context)
    {
        string body;
        using (var reader = new StreamReader(context.Request.InputStream, context.Request.ContentEncoding))
            body = await reader.ReadToEndAsync().ConfigureAwait(false);

        using var doc = JsonDocument.Parse(body);
        var root = doc.RootElement;
        var amount = root.TryGetProperty("amount", out var a) ? a.GetInt64() : 0;
        var currency = root.TryGetProperty("currency", out var c) ? c.GetString() ?? "NGN" : "NGN";
        var description = root.TryGetProperty("description", out var d) ? d.GetString() ?? "" : "";
        var customer = root.TryGetProperty("customer", out var cu) ? cu.GetString() ?? "" : "";

        long id;
        PaymentRequest req;
        lock (_gate)
        {
            id = ++_nextId;
            req = new PaymentRequest(id, $"{TerminalId}{id}", amount, currency, description, customer);
            _requests[id] = req;
        }

        // Simulate async customer payment after delay.
        _ = Task.Run(async () =>
        {
            await Task.Delay(PaymentDelay).ConfigureAwait(false);
            lock (_gate)
            {
                if (req.Status == "pending") { req.Status = "success"; req.Paid = true; }
            }
        });

        var json = JsonSerializer.Serialize(new
        {
            status = true,
            message = "Payment request created",
            data = new
            {
                id,
                offline_reference = req.OfflineReference,
                amount,
                currency,
                description,
                customer,
                status = "pending",
                paid = false,
            },
        });
        await WriteJsonAsync(context, HttpStatusCode.OK, json).ConfigureAwait(false);
    }

    private async Task HandlePresenceAsync(HttpListenerContext context)
    {
        var json = JsonSerializer.Serialize(new
        {
            status = true,
            message = "Terminal status retrieved",
            data = new { online = TerminalOnline, available = TerminalAvailable },
        });
        await WriteJsonAsync(context, HttpStatusCode.OK, json).ConfigureAwait(false);
    }

    private async Task HandlePushEventAsync(HttpListenerContext context)
    {
        string body;
        using (var reader = new StreamReader(context.Request.InputStream, context.Request.ContentEncoding))
            body = await reader.ReadToEndAsync().ConfigureAwait(false);

        using var doc = JsonDocument.Parse(body);
        var data = doc.RootElement.GetProperty("data");
        var id = data.GetProperty("id").GetInt64();
        var reference = data.GetProperty("reference").GetString() ?? "";

        if (!_requests.ContainsKey(id))
        {
            await WriteJsonAsync(context, HttpStatusCode.BadRequest, """{"status":false,"message":"payment request not found"}""").ConfigureAwait(false);
            return;
        }

        var eventId = $"evt_{Guid.NewGuid():N}"[..20];
        lock (_gate)
        {
            _events[eventId] = new TerminalEvent(eventId, TerminalId, id, reference, "delivered");
        }

        var json = JsonSerializer.Serialize(new
        {
            status = true,
            message = "Event sent to Terminal",
            data = new { id = eventId },
        });
        await WriteJsonAsync(context, HttpStatusCode.OK, json).ConfigureAwait(false);
    }

    private async Task HandleEventStatusAsync(HttpListenerContext context, string eventId)
    {
        TerminalEvent? evt;
        lock (_gate) { _events.TryGetValue(eventId, out evt); }
        if (evt is null)
        {
            await WriteJsonAsync(context, HttpStatusCode.NotFound, """{"status":false,"message":"event not found"}""").ConfigureAwait(false);
            return;
        }
        var json = JsonSerializer.Serialize(new
        {
            status = true,
            message = "Message Status Retrieved",
            data = new { delivered = evt.Delivered == "delivered" },
        });
        await WriteJsonAsync(context, HttpStatusCode.OK, json).ConfigureAwait(false);
    }

    private static async Task WriteJsonAsync(HttpListenerContext context, HttpStatusCode code, string json)
    {
        var bytes = Encoding.UTF8.GetBytes(json);
        context.Response.StatusCode = (int)code;
        context.Response.ContentType = "application/json";
        context.Response.ContentLength64 = bytes.Length;
        await context.Response.OutputStream.WriteAsync(bytes).ConfigureAwait(false);
        context.Response.Close();
    }

    private static int FindFreePort()
    {
        var listener = new System.Net.Sockets.TcpListener(IPAddress.Loopback, 0);
        listener.Start();
        var port = ((IPEndPoint)listener.LocalEndpoint).Port;
        listener.Stop();
        return port;
    }

    public void Dispose()
    {
        _stop.Cancel();
        try { _listener.Stop(); } catch { }
        try { _listener.Close(); } catch { }
    }

    private sealed record PaymentRequest(long Id, string OfflineReference, long Amount, string Currency,
        string Description, string Customer)
    {
        public string Status { get; set; } = "pending";
        public bool Paid { get; set; }
    }

    private sealed record TerminalEvent(string Id, string TerminalId, long PaymentRequestId,
        string Reference, string Delivered);
}
