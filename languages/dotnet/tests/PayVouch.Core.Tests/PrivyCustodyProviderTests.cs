using System.Net;
using System.Text;
using PayVouch.Core.Custody;
using PayVouch.Providers.Privy;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>PV-51: Privy custody adapter tests (fake HTTP, no network).</summary>
public class PrivyCustodyProviderTests
{
    private sealed class FakeHandler : HttpMessageHandler
    {
        public HttpStatusCode Status { get; set; } = HttpStatusCode.OK;
        public string ResponseBody { get; set; } = """{"method":"eth_signTransaction","data":{"signed_transaction":"0xsigned","encoding":"rlp"}}""";
        public string? LastAuthHeader { get; private set; }
        public string? LastAppIdHeader { get; private set; }
        public string? LastBody { get; private set; }

        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken)
        {
            LastAuthHeader = request.Headers.Authorization?.ToString();
            LastAppIdHeader = request.Headers.GetValues("privy-app-id").FirstOrDefault();
            LastBody = request.Content is null ? null : await request.Content.ReadAsStringAsync(cancellationToken);
            return new HttpResponseMessage(Status) { Content = new StringContent(ResponseBody, Encoding.UTF8, "application/json") };
        }
    }

    private static PrivyCustodyProvider Provider(HttpMessageHandler handler) =>
        new(new PrivyOptions("app-id", "app-secret", "wallet-1", "https://privy.test"), new HttpClient(handler));

    private static SigningRequest Request() =>
        CustodyAdapter.CreateRequest("digest-1", """{"to":"0xabc","value":"0x1","chain_id":1}""", "privy", DateTimeOffset.UtcNow);

    [Fact]
    public async Task Sign_success_returns_signed_transaction()
    {
        var handler = new FakeHandler();
        var result = await Provider(handler).SignAsync(Request());
        Assert.True(result.Success);
        Assert.Equal("0xsigned", result.Signature);
        Assert.Null(result.Error);
    }

    [Fact]
    public async Task Sign_sends_basic_auth_and_app_id_header()
    {
        var handler = new FakeHandler();
        await Provider(handler).SignAsync(Request());
        Assert.Equal("Basic YXBwLWlkOmFwcC1zZWNyZXQ=", handler.LastAuthHeader);
        Assert.Equal("app-id", handler.LastAppIdHeader);
    }

    [Fact]
    public async Task Sign_sends_eth_signTransaction_method()
    {
        var handler = new FakeHandler();
        await Provider(handler).SignAsync(Request());
        Assert.Contains("eth_signTransaction", handler.LastBody);
    }

    [Fact]
    public async Task Sign_http_error_returns_failure_with_status()
    {
        var handler = new FakeHandler { Status = HttpStatusCode.BadRequest, ResponseBody = """{"error":"policy_violation"}""" };
        var result = await Provider(handler).SignAsync(Request());
        Assert.False(result.Success);
        Assert.Contains("http_400", result.Error);
    }

    [Fact]
    public async Task Sign_invalid_payload_json_returns_failure()
    {
        var handler = new FakeHandler();
        var bad = new SigningRequest("r1", "d", "not-json", "privy", DateTimeOffset.UtcNow);
        var result = await Provider(handler).SignAsync(bad);
        Assert.False(result.Success);
        Assert.Contains("invalid_payload_json", result.Error);
    }

    [Fact]
    public async Task Sign_transport_error_returns_unknown_not_failure()
    {
        var handler = new ThrowingHandler();
        var result = await Provider(handler).SignAsync(Request());
        Assert.False(result.Success);
        Assert.Contains("transport_error", result.Error); // caller must treat as UNKNOWN, not rejected
    }

    private sealed class ThrowingHandler : HttpMessageHandler
    {
        protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken cancellationToken) =>
            throw new HttpRequestException("connection refused");
    }

    [Fact]
    public void Options_from_environment_returns_null_without_vars()
    {
        // Ensure no Privy vars leak from the test environment.
        var appId = Environment.GetEnvironmentVariable("PRIVY_APP_ID");
        var appSecret = Environment.GetEnvironmentVariable("PRIVY_APP_SECRET");
        var walletId = Environment.GetEnvironmentVariable("PRIVY_WALLET_ID");
        if (appId is null || appSecret is null || walletId is null)
            Assert.Null(PrivyOptions.FromEnvironment());
    }
}

/// <summary>Opt-in live sandbox probe. Requires PRIVY_* env vars and PAYVOUCH_PRIVY_LIVE=1.</summary>
public class PrivySandboxProbeTests
{
    [Fact]
    public async Task Sandbox_sign_probe()
    {
        if (Environment.GetEnvironmentVariable("PAYVOUCH_PRIVY_LIVE") != "1")
            return; // opt-in only
        var options = PrivyOptions.FromEnvironment();
        Assert.NotNull(options);
        var signers = PrivyAuthorizationSigner.FromEnvironment();
        var provider = new PrivyCustodyProvider(options!, authorizationSigners: signers);
        var request = CustodyAdapter.CreateRequest("probe", """
            {"to":"0x0000000000000000000000000000000000000000","value":"0x0","chain_id":11155111,"data":"0x","gas_limit":"0x5208","nonce":0,"max_fee_per_gas":"0x3b9aca00","max_priority_fee_per_gas":"0x3b9aca00"}
            """, "privy", DateTimeOffset.UtcNow);
        var result = await provider.SignAsync(request);
        Assert.True(result.Success, result.Error);
        Assert.NotNull(result.Signature);
    }
}
