using System.Net;
using System.Text;
using PayVouch.Core.Providers;
using PayVouch.Providers.Paystack;
using MoneyAmount = PayVouch.Core.Money.Money;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>Unit tests for the Paystack adapter using a stub HTTP handler. No live calls.</summary>
public class PaystackAdapterTests
{
    private sealed class StubHandler : HttpMessageHandler
    {
        private readonly Func<HttpRequestMessage, HttpResponseMessage> _responder;
        public List<HttpRequestMessage> Requests { get; } = new();
        public StubHandler(Func<HttpRequestMessage, HttpResponseMessage> responder) => _responder = responder;
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            Requests.Add(request);
            return Task.FromResult(_responder(request));
        }
    }

    private static PaystackAdapter AdapterWith(StubHandler handler, string? payerEmail = "payer@example.com")
    {
        var options = new PaystackOptions("sk_test_fake", null, "https://api.paystack.co", "http://localhost/callback", payerEmail);
        var http = new HttpClient(handler);
        return new PaystackAdapter(options, http);
    }

    private static InitiateRequest Req(string reference = "pv-test-001") =>
        new(reference, MoneyAmount.Of(10000, "NGN"), "payer@example.com", "payee", "order-1", ["card"], null);

    [Fact]
    public async Task Initiate_returns_authorization_url()
    {
        var handler = new StubHandler(_ => new HttpResponseMessage(HttpStatusCode.OK)
        {
            Content = new StringContent("""{"status":true,"message":"Authorization URL created","data":{"authorization_url":"https://checkout.paystack.com/abc","access_code":"abc","reference":"pv-test-001"}}""", Encoding.UTF8, "application/json"),
        });
        var adapter = AdapterWith(handler);
        var result = await adapter.InitiateAsync(Req());
        Assert.True(result.Accepted);
        Assert.Equal("pv-test-001", result.ProviderRef);
        Assert.NotNull(result.NextAction);
        Assert.Equal("redirect", result.NextAction!.Kind);
        Assert.Contains("checkout.paystack.com", result.NextAction.Url);
    }

    [Fact]
    public async Task Initiate_rejects_invalid_reference()
    {
        var handler = new StubHandler(_ => throw new InvalidOperationException("should not be called"));
        var adapter = AdapterWith(handler);
        var result = await adapter.InitiateAsync(Req("bad ref!"));
        Assert.False(result.Accepted);
        Assert.Equal(ProviderErrorKind.InvalidRequest, result.Error!.Kind);
    }

    [Fact]
    public async Task Initiate_maps_provider_error()
    {
        var handler = new StubHandler(_ => new HttpResponseMessage(HttpStatusCode.BadRequest)
        {
            Content = new StringContent("""{"status":false,"message":"Invalid amount"}""", Encoding.UTF8, "application/json"),
        });
        var adapter = AdapterWith(handler);
        var result = await adapter.InitiateAsync(Req());
        Assert.False(result.Accepted);
        Assert.Equal(ProviderErrorKind.InvalidRequest, result.Error!.Kind);
    }

    [Fact]
    public async Task QueryStatus_maps_success()
    {
        var handler = new StubHandler(_ => new HttpResponseMessage(HttpStatusCode.OK)
        {
            Content = new StringContent("""{"status":true,"data":{"status":"success","amount":10000,"currency":"NGN"}}""", Encoding.UTF8, "application/json"),
        });
        var adapter = AdapterWith(handler);
        var result = await adapter.QueryStatusAsync("pv-test-001");
        Assert.Equal("accepted", result.Status);
        Assert.Equal(10000, result.AmountMinor);
        Assert.Equal("NGN", result.Currency);
    }

    [Fact]
    public async Task QueryStatus_maps_failed()
    {
        var handler = new StubHandler(_ => new HttpResponseMessage(HttpStatusCode.OK)
        {
            Content = new StringContent("""{"status":true,"data":{"status":"failed","amount":10000,"currency":"NGN"}}""", Encoding.UTF8, "application/json"),
        });
        var adapter = AdapterWith(handler);
        var result = await adapter.QueryStatusAsync("pv-test-001");
        Assert.Equal("rejected", result.Status);
    }

    [Fact]
    public async Task QueryStatus_maps_not_found()
    {
        var handler = new StubHandler(_ => new HttpResponseMessage(HttpStatusCode.OK)
        {
            Content = new StringContent("""{"status":false,"message":"Transaction reference not found"}""", Encoding.UTF8, "application/json"),
        });
        var adapter = AdapterWith(handler);
        var result = await adapter.QueryStatusAsync("pv-missing");
        Assert.Equal("not_found", result.Status);
    }

    [Fact]
    public async Task QueryStatus_not_found_http400_with_code()
    {
        // Real Paystack shape observed 2026-11-29: HTTP 400, code transaction_not_found.
        var handler = new StubHandler(_ => new HttpResponseMessage(HttpStatusCode.BadRequest)
        {
            Content = new StringContent("""{"status":false,"message":"Transaction reference not found.","code":"transaction_not_found"}""", Encoding.UTF8, "application/json"),
        });
        var adapter = AdapterWith(handler);
        var result = await adapter.QueryStatusAsync("pv-missing");
        Assert.Equal("not_found", result.Status);
        Assert.Equal("transaction_not_found", result.Error!.ProviderCode);
    }

    [Fact]
    public async Task QueryStatus_abandoned_is_unknown()
    {
        // Sandbox-verified: unpaid initialized transaction reports "abandoned" but may still be payable.
        var handler = new StubHandler(_ => new HttpResponseMessage(HttpStatusCode.OK)
        {
            Content = new StringContent("""{"status":true,"data":{"status":"abandoned","amount":10000,"currency":"NGN"}}""", Encoding.UTF8, "application/json"),
        });
        var adapter = AdapterWith(handler);
        var result = await adapter.QueryStatusAsync("pv-test-001");
        Assert.Equal("unknown", result.Status);
    }

    [Fact]
    public async Task QueryStatus_unknown_for_pending()
    {
        var handler = new StubHandler(_ => new HttpResponseMessage(HttpStatusCode.OK)
        {
            Content = new StringContent("""{"status":true,"data":{"status":"pending","amount":10000,"currency":"NGN"}}""", Encoding.UTF8, "application/json"),
        });
        var adapter = AdapterWith(handler);
        var result = await adapter.QueryStatusAsync("pv-test-001");
        Assert.Equal("unknown", result.Status);
    }

    [Fact]
    public async Task Webhook_valid_signature()
    {
        var secret = "sk_test_fake";
        var body = """{"event":"charge.success","data":{"reference":"pv-test-001"}}""";
        var signature = Convert.ToHexString(
            System.Security.Cryptography.HMACSHA512.HashData(
                Encoding.UTF8.GetBytes(secret), Encoding.UTF8.GetBytes(body))).ToLowerInvariant();

        var handler = new StubHandler(_ => throw new InvalidOperationException("no HTTP expected"));
        var adapter = AdapterWith(handler);
        var headers = new Dictionary<string, string> { ["x-paystack-signature"] = signature };
        var result = await adapter.VerifyWebhookAsync(Encoding.UTF8.GetBytes(body), headers);
        Assert.True(result.Verified);
        Assert.Equal("charge.success", result.EventType);
    }

    [Fact]
    public async Task Webhook_invalid_signature()
    {
        var body = """{"event":"charge.success"}""";
        var handler = new StubHandler(_ => throw new InvalidOperationException("no HTTP expected"));
        var adapter = AdapterWith(handler);
        var headers = new Dictionary<string, string> { ["x-paystack-signature"] = "deadbeef" };
        var result = await adapter.VerifyWebhookAsync(Encoding.UTF8.GetBytes(body), headers);
        Assert.False(result.Verified);
        Assert.Equal(ProviderErrorKind.Authentication, result.Error!.Kind);
    }

    [Fact]
    public async Task Webhook_missing_signature()
    {
        var handler = new StubHandler(_ => throw new InvalidOperationException("no HTTP expected"));
        var adapter = AdapterWith(handler);
        var result = await adapter.VerifyWebhookAsync(Encoding.UTF8.GetBytes("{}"), new Dictionary<string, string>());
        Assert.False(result.Verified);
    }

    [Fact]
    public void Capabilities_declared()
    {
        var handler = new StubHandler(_ => throw new InvalidOperationException("no HTTP expected"));
        var adapter = AdapterWith(handler);
        Assert.True(adapter.Capabilities.Initiate);
        Assert.True(adapter.Capabilities.StatusQuery);
        Assert.True(adapter.Capabilities.WebhookVerification);
        Assert.False(adapter.Capabilities.Refund);
    }
}
