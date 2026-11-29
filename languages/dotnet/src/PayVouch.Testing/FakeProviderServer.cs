using System.Net;
using System.Text;
using System.Text.Json;

namespace PayVouch.Testing;

/// <summary>
/// Serves the fake provider over HTTP for contract tests. Labelled fake everywhere.
/// Endpoints: POST /initiate, GET /status/{ref}, POST /webhook.
/// </summary>
public sealed class FakeProviderServer : IDisposable
{
    private readonly HttpListener _listener = new();
    private readonly CancellationTokenSource _stop = new();
    private readonly Dictionary<string, Queue<FakeBehaviour>> _scripts = new(StringComparer.Ordinal);
    private Task? _loop;
    private FakeBehaviour _defaultBehaviour = FakeBehaviour.Accept;

    public FakeProviderServer()
    {
        Port = FindFreePort();
        _listener.Prefixes.Add($"http://127.0.0.1:{Port}/");
    }

    public int Port { get; }
    public string BaseUrl => $"http://127.0.0.1:{Port}";

    public void Start()
    {
        _listener.Start();
        _loop = Task.Run(AcceptLoopAsync);
    }

    /// <summary>Script the behaviour for a reference. Last scripted behaviour repeats.</summary>
    public void Script(string reference, params FakeBehaviour[] behaviours) =>
        _scripts[reference] = new Queue<FakeBehaviour>(behaviours);

    public void SetDefault(FakeBehaviour behaviour) => _defaultBehaviour = behaviour;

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
            if (context.Request.HttpMethod == "POST" && path == "/initiate")
                await HandleInitiateAsync(context).ConfigureAwait(false);
            else if (context.Request.HttpMethod == "GET" && path.StartsWith("/status/", StringComparison.Ordinal))
                await HandleStatusAsync(context, path["/status/".Length..]).ConfigureAwait(false);
            else if (context.Request.HttpMethod == "POST" && path == "/webhook")
                await HandleWebhookAsync(context).ConfigureAwait(false);
            else
            {
                context.Response.StatusCode = 404;
                context.Response.Close();
            }
        }
        catch (Exception)
        {
            try { context.Response.Close(); } catch { }
        }
    }

    private FakeBehaviour NextBehaviour(string reference, bool consume = true)
    {
        if (_scripts.TryGetValue(reference, out var queue) && queue.Count > 0)
        {
            var next = queue.Peek();
            if (consume) queue.Dequeue();
            if (queue.Count == 0) _scripts.Remove(reference);
            return next;
        }
        return _defaultBehaviour;
    }

    private async Task HandleInitiateAsync(HttpListenerContext context)
    {
        using var reader = new StreamReader(context.Request.InputStream, Encoding.UTF8);
        var body = await reader.ReadToEndAsync().ConfigureAwait(false);
        using var doc = JsonDocument.Parse(body);
        var reference = doc.RootElement.GetProperty("reference").GetString()!;

        switch (NextBehaviour(reference))
        {
            case FakeBehaviour.Delay:
                await Task.Delay(TimeSpan.FromSeconds(30), _stop.Token).ConfigureAwait(false);
                break;
            case FakeBehaviour.LoseResponse:
            case FakeBehaviour.AcceptThenLoseResponse:
                // Provider may have accepted; the response is lost. Empty 200 -> client cannot parse -> Unknown.
                context.Response.StatusCode = 200;
                context.Response.ContentLength64 = 0;
                context.Response.Close();
                return;
            case FakeBehaviour.Reject:
                await WriteJsonAsync(context, """{"accepted":false,"error":{"kind":"Rejected","code":"fake_decline","message":"fake declined"}}""").ConfigureAwait(false);
                return;
            case FakeBehaviour.Redirect:
                var url = $"{BaseUrl}/pay?ref={Uri.EscapeDataString(reference)}";
                await WriteJsonAsync(context, $$$"""{"accepted":true,"providerRef":"fake-{{{reference}}}","nextAction":{"kind":"redirect","url":"{{{url}}}","expiresAt":"{{{DateTimeOffset.UtcNow.AddMinutes(10):O}}}"}}""").ConfigureAwait(false);
                return;
            default:
                await WriteJsonAsync(context, $$$"""{"accepted":true,"providerRef":"fake-{{{reference}}}"}""").ConfigureAwait(false);
                return;
        }
    }

    private async Task HandleStatusAsync(HttpListenerContext context, string reference)
    {
        var status = NextBehaviour(reference, consume: false) switch
        {
            FakeBehaviour.Reject => "rejected",
            FakeBehaviour.NotFound => "not_found",
            _ => "accepted",
        };
        await WriteJsonAsync(context, $$"""{"status":"{{status}}","providerRef":"fake-{{reference}}","amountMinor":10000,"currency":"NGN"}""").ConfigureAwait(false);
    }

    private static async Task HandleWebhookAsync(HttpListenerContext context)
    {
        using var reader = new StreamReader(context.Request.InputStream, Encoding.UTF8);
        var body = await reader.ReadToEndAsync().ConfigureAwait(false);
        var signature = Convert.ToHexString(
            System.Security.Cryptography.HMACSHA256.HashData(Encoding.UTF8.GetBytes("test-webhook-secret"), Encoding.UTF8.GetBytes(body))).ToLowerInvariant();
        context.Response.Headers["x-fake-signature"] = signature;
        context.Response.ContentType = "application/json";
        var bytes = Encoding.UTF8.GetBytes(body);
        await context.Response.OutputStream.WriteAsync(bytes).ConfigureAwait(false);
        context.Response.Close();
    }

    private static async Task WriteJsonAsync(HttpListenerContext context, string json)
    {
        context.Response.ContentType = "application/json";
        var bytes = Encoding.UTF8.GetBytes(json);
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
        try { _loop?.Wait(TimeSpan.FromSeconds(2)); } catch { }
        _stop.Dispose();
    }
}
