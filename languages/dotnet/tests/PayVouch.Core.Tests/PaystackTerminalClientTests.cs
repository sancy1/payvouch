using System.Net;
using System.Text;
using PayVouch.Providers.Paystack;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>Paystack Terminal client tests (fake HTTP, no network).</summary>
public class PaystackTerminalClientTests
{
    private sealed class FakeHandler : HttpMessageHandler
    {
        public string? LastUrl { get; private set; }
        public string? LastBody { get; private set; }
        public string ResponseBody { get; set; } = """{"status":true,"data":{}}""";
        public HttpStatusCode Status { get; set; } = HttpStatusCode.OK;

        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            LastUrl = request.RequestUri?.ToString();
            LastBody = request.Content is null ? null : await request.Content.ReadAsStringAsync(cancellationToken);
            return new HttpResponseMessage(Status) { Content = new StringContent(ResponseBody, Encoding.UTF8, "application/json") };
        }
    }

    private static PaystackTerminalClient Client(FakeHandler handler) =>
        new(new PaystackOptions("sk_test_x", null, "https://paystack.test", "http://localhost"), new HttpClient(handler));

    [Fact]
    public async Task Create_payment_request_returns_id_and_offline_reference()
    {
        var handler = new FakeHandler { ResponseBody = """{"status":true,"data":{"id":6304434,"offline_reference":"4634336304434"}}""" };
        var result = await Client(handler).CreatePaymentRequestAsync("CUS_123", 5000, "NGN", "test", default);
        Assert.NotNull(result);
        Assert.Equal(6304434, result!.Value.Id);
        Assert.Equal("4634336304434", result.Value.OfflineReference);
        Assert.Contains("paymentrequest", handler.LastUrl);
    }

    [Fact]
    public async Task Check_presence_returns_online_and_available()
    {
        var handler = new FakeHandler { ResponseBody = """{"status":true,"data":{"online":true,"available":true}}""" };
        var result = await Client(handler).CheckPresenceAsync("TERM_123", default);
        Assert.NotNull(result);
        Assert.True(result!.Value.Online);
        Assert.True(result.Value.Available);
    }

    [Fact]
    public async Task Push_to_terminal_sends_invoice_event()
    {
        var handler = new FakeHandler { ResponseBody = """{"status":true,"data":{"id":"evt_123"}}""" };
        var result = await Client(handler).PushToTerminalAsync("TERM_123", 6304434, "4634336304434", default);
        Assert.Equal("evt_123", result);
        Assert.Contains("terminal/TERM_123/event", handler.LastUrl);
        Assert.Contains("invoice", handler.LastBody);
        Assert.Contains("process", handler.LastBody);
        Assert.Contains("4634336304434", handler.LastBody);
    }

    [Fact]
    public async Task Check_event_status_returns_delivered()
    {
        var handler = new FakeHandler { ResponseBody = """{"status":true,"data":{"delivered":true}}""" };
        var result = await Client(handler).CheckEventStatusAsync("TERM_123", "evt_123", default);
        Assert.True(result);
    }

    [Fact]
    public async Task Http_error_returns_null()
    {
        var handler = new FakeHandler { Status = HttpStatusCode.BadRequest };
        var result = await Client(handler).CheckPresenceAsync("TERM_123", default);
        Assert.Null(result);
    }
}
