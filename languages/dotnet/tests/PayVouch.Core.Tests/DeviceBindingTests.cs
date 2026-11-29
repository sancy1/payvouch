using PayVouch.Core.Security;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.5-S4-U/I/S: device binding and safe recovery.</summary>
public class DeviceBindingTests
{
    [Fact]
    public void Device_bound_sessions()
    {
        var session = DeviceBinding.CreateSession("user-1", "device-1", TimeSpan.FromHours(1));
        Assert.Equal("device-1", session.DeviceId);
        Assert.True(DeviceBinding.IsValidForDevice(session, "device-1", DateTimeOffset.UtcNow));
        Assert.False(DeviceBinding.IsValidForDevice(session, "device-2", DateTimeOffset.UtcNow));
    }

    [Fact]
    public void Cooling_period_and_lower_limits()
    {
        var recoveryAt = DateTimeOffset.UtcNow;
        var duringCooling = recoveryAt.AddHours(1);
        var afterCooling = recoveryAt.AddHours(25);

        // During cooling: small amount allowed, large blocked.
        Assert.True(RecoveryPolicy.IsAllowedDuringCooling(5000, recoveryAt, duringCooling));
        Assert.False(RecoveryPolicy.IsAllowedDuringCooling(20000, recoveryAt, duringCooling));

        // After cooling: all allowed.
        Assert.True(RecoveryPolicy.IsAllowedDuringCooling(20000, recoveryAt, afterCooling));
    }

    [Fact]
    public void No_sms_only_recovery_for_high_risk()
    {
        Assert.False(RecoveryPolicy.IsRecoveryMethodAllowed("sms", isHighRisk: true));
        Assert.True(RecoveryPolicy.IsRecoveryMethodAllowed("email", isHighRisk: true));
        Assert.True(RecoveryPolicy.IsRecoveryMethodAllowed("sms", isHighRisk: false));
    }

    [Fact]
    public void Notify_trusted_channel()
    {
        var evt = RecoveryPolicy.CreateRecoveryEvent("user-1", "password reset", "email:user@example.com");
        Assert.Equal("email:user@example.com", evt.TrustedChannelNotified);
        Assert.Equal("password reset", evt.Reason);
    }

    [Fact]
    public void Takeover_simulation()
    {
        // Attacker recovers account; cooling period limits damage.
        var recoveryAt = DateTimeOffset.UtcNow;
        var now = recoveryAt.AddHours(1);
        // Attacker tries to drain 50000; blocked by post-recovery limit.
        Assert.False(RecoveryPolicy.IsAllowedDuringCooling(50000, recoveryAt, now));
        // Attacker tries small amount; allowed but limited.
        Assert.True(RecoveryPolicy.IsAllowedDuringCooling(5000, recoveryAt, now));
    }

    [Fact]
    public void Recover_test_account_smoke()
    {
        var session = DeviceBinding.CreateSession("user-1", "device-new", TimeSpan.FromHours(1), isRecovery: true);
        Assert.True(session.IsRecoverySession);
        var evt = RecoveryPolicy.CreateRecoveryEvent("user-1", "device change", "email:user@example.com");
        Assert.NotNull(evt);
    }
}
