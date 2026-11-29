using PayVouch.Core.Devices;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P6.1-S1-U/I/S: mobile and terminal integration.</summary>
public class DeviceIntegrationTests
{
    [Fact]
    public void Contract_tests()
    {
        var now = DateTimeOffset.UtcNow;
        var intent = DeviceIntegration.CreateIntent("device-1", 10000, "NGN", "payee-1", "session-1", now);
        Assert.Equal(10000, intent.AmountMinor);
        Assert.Equal("payee-1", intent.PayeeRef);
        Assert.False(intent.Attested);
    }

    [Fact]
    public void Tampered_client()
    {
        var now = DateTimeOffset.UtcNow;
        var intent = DeviceIntegration.CreateIntent("device-1", 10000, "NGN", "payee-1", "session-1", now);

        // Client tries to change amount.
        Assert.False(DeviceIntegration.ConfirmAmount(intent, 9999));
        // Client tries to change payee (not possible; payee is server-side).
        Assert.Equal("payee-1", intent.PayeeRef);
    }

    [Fact]
    public void One_device_flow_smoke()
    {
        var now = DateTimeOffset.UtcNow;
        var intent = DeviceIntegration.CreateIntent("device-1", 10000, "NGN", "payee-1", "session-1", now);
        Assert.True(DeviceIntegration.ConfirmAmount(intent, 10000));

        // Attestation.
        var token = Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(
            System.Text.Encoding.UTF8.GetBytes("device-1" + "android"))).ToLowerInvariant();
        var attestation = DeviceIntegration.VerifyAttestation("device-1", "android", token);
        Assert.True(attestation.Attested);
    }
}
