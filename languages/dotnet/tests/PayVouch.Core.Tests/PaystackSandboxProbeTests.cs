using PayVouch.Core.Money;
using PayVouch.Core.Providers;
using PayVouch.Providers.Paystack;
using MoneyAmount = PayVouch.Core.Money.Money;
using Xunit;
using Xunit.Abstractions;

namespace PayVouch.Core.Tests;

/// <summary>
/// LIVE Paystack sandbox probes. Opt-in only: requires PAYVOUCH_PAYSTACK_LIVE=1 and
/// PAYSTACK_SECRET_KEY (+ optional PAYSTACK_PUBLIC_KEY, PAYSTACK_PAYER_EMAIL).
/// Never runs in CI. Used to verify real provider behaviour for the profile.
/// </summary>
public class PaystackSandboxProbeTests
{
    private static readonly string[] KnownStatuses = ["unknown", "accepted", "rejected"];
    private static readonly string[] VerifyStatuses = ["not_found", "unknown"];

    private readonly ITestOutputHelper _output;
    public PaystackSandboxProbeTests(ITestOutputHelper output) => _output = output;

    private static bool Enabled =>
        Environment.GetEnvironmentVariable("PAYVOUCH_PAYSTACK_LIVE") == "1"
        && !string.IsNullOrEmpty(Environment.GetEnvironmentVariable("PAYSTACK_SECRET_KEY"));

    private static PaystackAdapter Adapter() => new(PaystackOptions.FromEnvironment());

    [Fact]
    public async Task Probe_initialize_and_verify()
    {
        if (!Enabled) return; // opt-in only

        var adapter = Adapter();
        var reference = "pvprobe-" + Guid.NewGuid().ToString("N")[..12];
        var request = new InitiateRequest(reference, MoneyAmount.Of(10000, "NGN"), "payer", "payee", "sandbox-probe", ["card"], null);

        var init = await adapter.InitiateAsync(request);
        _output.WriteLine($"initiate: accepted={init.Accepted} ref={init.ProviderRef} nextAction={init.NextAction?.Url} error={init.Error?.Kind}:{init.Error?.Message}");
        Assert.True(init.Accepted, $"initialize failed: {init.Error?.Message}");
        Assert.NotNull(init.NextAction);

        // Verify immediately: should be pending/unknown (not yet paid).
        var status = await adapter.QueryStatusAsync(reference);
        _output.WriteLine($"verify(initial): status={status.Status} amount={status.AmountMinor} {status.Currency} error={status.Error?.Kind}");
        Assert.Contains(status.Status, KnownStatuses);
    }

    [Fact]
    public async Task Probe_verify_unknown_reference()
    {
        if (!Enabled) return;

        var adapter = Adapter();
        var status = await adapter.QueryStatusAsync("pvprobe-nonexistent-" + Guid.NewGuid().ToString("N")[..8]);
        _output.WriteLine($"verify(missing): status={status.Status} error={status.Error?.Kind}:{status.Error?.ProviderCode}");
        // Documents real not-found behaviour for the profile.
        Assert.Contains(status.Status, VerifyStatuses);
    }

    [Fact]
    public async Task Probe_webhook_signature_roundtrip()
    {
        if (!Enabled) return;

        var adapter = Adapter();
        var secret = Environment.GetEnvironmentVariable("PAYSTACK_SECRET_KEY")!;
        var body = """{"event":"charge.success","data":{"reference":"pvprobe-test"}}""";
        var signature = Convert.ToHexString(
            System.Security.Cryptography.HMACSHA512.HashData(
                System.Text.Encoding.UTF8.GetBytes(secret), System.Text.Encoding.UTF8.GetBytes(body))).ToLowerInvariant();

        var headers = new Dictionary<string, string> { ["x-paystack-signature"] = signature };
        var result = await adapter.VerifyWebhookAsync(System.Text.Encoding.UTF8.GetBytes(body), headers);
        Assert.True(result.Verified);
        Assert.Equal("charge.success", result.EventType);

        var bad = await adapter.VerifyWebhookAsync(System.Text.Encoding.UTF8.GetBytes(body),
            new Dictionary<string, string> { ["x-paystack-signature"] = "bad" });
        Assert.False(bad.Verified);
    }
}
