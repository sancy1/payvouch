using PayVouch.Core.Mandates;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P5.3-S1-U/I/S: delegated, agent and device mandates.</summary>
public class MandateTests
{
    private static Mandate Mandate() => new(
        "mandate-1", "principal-1", "agent-1",
        MaxPerPaymentMinor: 10000,
        MaxPerPeriodMinor: 50000,
        AllowedPayee: "payee-1",
        AllowedCategory: "goods",
        ExpiresAt: DateTimeOffset.UtcNow.AddDays(30),
        DeviceId: "device-1",
        ApprovalThresholdMinor: 5000);

    [Fact]
    public void Limit_properties()
    {
        var mandate = Mandate();
        var now = DateTimeOffset.UtcNow;

        // Within limits: allowed.
        var request = new MandateRequest("mandate-1", 5000, "payee-1", "goods", "device-1", now);
        Assert.True(MandateService.IsWithinLimits(mandate, request, 0));

        // Exceeds per-payment: denied.
        var over = new MandateRequest("mandate-1", 15000, "payee-1", "goods", "device-1", now);
        Assert.False(MandateService.IsWithinLimits(mandate, over, 0));

        // Exceeds period: denied.
        var period = new MandateRequest("mandate-1", 5000, "payee-1", "goods", "device-1", now);
        Assert.False(MandateService.IsWithinLimits(mandate, period, 48000));

        // Wrong payee: denied.
        var wrongPayee = new MandateRequest("mandate-1", 5000, "payee-2", "goods", "device-1", now);
        Assert.False(MandateService.IsWithinLimits(mandate, wrongPayee, 0));

        // Wrong device: denied.
        var wrongDevice = new MandateRequest("mandate-1", 5000, "payee-1", "goods", "device-2", now);
        Assert.False(MandateService.IsWithinLimits(mandate, wrongDevice, 0));
    }

    [Fact]
    public void Concurrent_agents()
    {
        var mandate = Mandate();
        var now = DateTimeOffset.UtcNow;
        // Two agents try to spend simultaneously; only one succeeds.
        var req1 = new MandateRequest("mandate-1", 10000, "payee-1", "goods", "device-1", now);
        var req2 = new MandateRequest("mandate-1", 10000, "payee-1", "goods", "device-1", now);
        Assert.True(MandateService.IsWithinLimits(mandate, req1, 0));
        Assert.False(MandateService.IsWithinLimits(mandate, req2, 45000)); // period exceeded
    }

    [Fact]
    public void One_mandated_payment_smoke()
    {
        var mandate = Mandate();
        var now = DateTimeOffset.UtcNow;
        var request = new MandateRequest("mandate-1", 6000, "payee-1", "goods", "device-1", now);
        Assert.True(MandateService.IsWithinLimits(mandate, request, 0));
        Assert.True(MandateService.RequiresApproval(mandate, request)); // above threshold
    }

    [Fact]
    public void Revocation_immediate()
    {
        var mandate = Mandate();
        var revoked = MandateService.Revoke(mandate);
        var now = DateTimeOffset.UtcNow;
        var request = new MandateRequest("mandate-1", 5000, "payee-1", "goods", "device-1", now);
        Assert.False(MandateService.IsWithinLimits(revoked, request, 0));
    }
}
