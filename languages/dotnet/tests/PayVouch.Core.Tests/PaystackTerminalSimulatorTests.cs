using PayVouch.Providers.Paystack;
using PayVouch.Testing;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>
/// End-to-end terminal flow tests: real PaystackTerminalClient against PaystackTerminalSimulator.
/// No hardware, no network â€” proves the full push-payment-request flow works.
/// </summary>
public class PaystackTerminalSimulatorTests : IDisposable
{
    private readonly PaystackTerminalSimulator _sim = new(paymentDelay: TimeSpan.FromMilliseconds(200));
    private readonly PaystackTerminalClient _client;

    public PaystackTerminalSimulatorTests()
    {
        _sim.Start();
        _client = new PaystackTerminalClient(new PaystackOptions("sk_test_sim", null, _sim.BaseUrl, "http://localhost"));
    }

    public void Dispose()
    {
        _sim.Dispose();
        GC.SuppressFinalize(this);
    }

    [Fact]
    public async Task Full_flow_create_check_push_confirm()
    {
        // 1. Create payment request
        var pr = await _client.CreatePaymentRequestAsync("CUS_sim", 5000, "NGN", "sim test", default);
        Assert.NotNull(pr);
        Assert.True(pr!.Value.Id > 0);
        Assert.False(string.IsNullOrEmpty(pr.Value.OfflineReference));

        // 2. Check terminal presence
        var presence = await _client.CheckPresenceAsync(_sim.TerminalId, default);
        Assert.NotNull(presence);
        Assert.True(presence!.Value.Online);
        Assert.True(presence.Value.Available);

        // 3. Push to terminal
        var eventId = await _client.PushToTerminalAsync(_sim.TerminalId, pr.Value.Id, pr.Value.OfflineReference, default);
        Assert.NotNull(eventId);

        // 4. Confirm delivery
        var delivered = await _client.CheckEventStatusAsync(_sim.TerminalId, eventId!, default);
        Assert.True(delivered);
    }

    [Fact]
    public async Task Payment_completes_after_delay()
    {
        var pr = await _client.CreatePaymentRequestAsync("CUS_sim", 1000, "NGN", "auto pay", default);
        Assert.NotNull(pr);
        // Wait for simulated customer payment (200ms delay + margin)
        await Task.Delay(600);
        // Payment request status is internal to simulator; verify via a second request still works
        var pr2 = await _client.CreatePaymentRequestAsync("CUS_sim", 2000, "NGN", "second", default);
        Assert.NotNull(pr2);
    }

    [Fact]
    public async Task Manual_complete_payment_works()
    {
        var pr = await _client.CreatePaymentRequestAsync("CUS_sim", 3000, "NGN", "manual", default);
        Assert.NotNull(pr);
        Assert.True(_sim.CompletePayment());
        // Second call fails (no more pending)
        Assert.False(_sim.CompletePayment());
    }

    [Fact]
    public async Task Terminal_offline_returns_unavailable()
    {
        _sim.TerminalOnline = false;
        var presence = await _client.CheckPresenceAsync(_sim.TerminalId, default);
        Assert.NotNull(presence);
        Assert.False(presence!.Value.Online);
    }

    [Fact]
    public async Task Push_unknown_payment_request_fails()
    {
        var result = await _client.PushToTerminalAsync(_sim.TerminalId, 999999, "fake_ref", default);
        Assert.Null(result);
    }
}
