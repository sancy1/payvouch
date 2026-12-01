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

        // Attestation: keyed HMAC token verifies; unkeyed/forged tokens do not.
        var key = System.Text.Encoding.UTF8.GetBytes("test-attestation-key-32bytes!!");
        var token = DeviceIntegration.CreateAttestationToken("device-1", "android", key);
        var attestation = DeviceIntegration.VerifyAttestation("device-1", "android", token, key);
        Assert.True(attestation.Attested);

        // Forged token (public hash, no key) must be rejected.
        var forged = Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(
            System.Text.Encoding.UTF8.GetBytes("device-1" + "android"))).ToLowerInvariant();
        Assert.False(DeviceIntegration.VerifyAttestation("device-1", "android", forged, key).Attested);
        // Wrong key must be rejected.
        var wrongKey = System.Text.Encoding.UTF8.GetBytes("wrong-attestation-key-32bytes!!!");
        Assert.False(DeviceIntegration.VerifyAttestation("device-1", "android", token, wrongKey).Attested);
    }
}
