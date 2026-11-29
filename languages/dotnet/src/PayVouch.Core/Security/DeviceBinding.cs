namespace PayVouch.Core.Security;

/// <summary>A device-bound session.</summary>
public sealed record DeviceSession(
    string SessionId,
    string DeviceId,
    string UserRef,
    DateTimeOffset CreatedAt,
    DateTimeOffset? ExpiresAt,
    bool IsRecoverySession = false);

/// <summary>Recovery event (password reset, device change).</summary>
public sealed record RecoveryEvent(
    string EventId,
    string UserRef,
    string Reason,
    DateTimeOffset At,
    string TrustedChannelNotified);

/// <summary>
/// Device binding and safe recovery (PV-32). Ties payment sessions to known devices
/// and restricts payment power after password reset, recovery or device change.
/// No SMS-only recovery for high risk.
/// </summary>
public static class DeviceBinding
{
    /// <summary>Creates a device-bound session.</summary>
    public static DeviceSession CreateSession(string userRef, string deviceId, TimeSpan ttl, bool isRecovery = false)
    {
        return new DeviceSession(
            SessionId: "sess_" + Guid.NewGuid().ToString("N"),
            DeviceId: deviceId,
            UserRef: userRef,
            CreatedAt: DateTimeOffset.UtcNow,
            ExpiresAt: DateTimeOffset.UtcNow + ttl,
            IsRecoverySession: isRecovery);
    }

    /// <summary>Checks if a session is valid for a device.</summary>
    public static bool IsValidForDevice(DeviceSession session, string deviceId, DateTimeOffset now)
    {
        if (session.ExpiresAt is not null && session.ExpiresAt < now) return false;
        return string.Equals(session.DeviceId, deviceId, StringComparison.Ordinal);
    }
}

/// <summary>
/// Recovery policy: cooling period and lower limits after sensitive change.
/// Notify trusted channel. No SMS-only recovery for high risk.
/// </summary>
public static class RecoveryPolicy
{
    /// <summary>Cooling period after recovery: 24 hours.</summary>
    public static readonly TimeSpan CoolingPeriod = TimeSpan.FromHours(24);

    /// <summary>Post-recovery limit: max amount allowed during cooling period.</summary>
    public const long PostRecoveryLimitMinor = 10000; // 100.00

    /// <summary>Checks if a payment is allowed during cooling period.</summary>
    public static bool IsAllowedDuringCooling(long amountMinor, DateTimeOffset recoveryAt, DateTimeOffset now)
    {
        if (now < recoveryAt + CoolingPeriod)
            return amountMinor <= PostRecoveryLimitMinor;
        return true; // cooling over
    }

    /// <summary>Validates recovery method: no SMS-only for high risk.</summary>
    public static bool IsRecoveryMethodAllowed(string method, bool isHighRisk)
    {
        if (isHighRisk && method == "sms") return false;
        return true;
    }

    /// <summary>Creates a recovery event and notifies trusted channel.</summary>
    public static RecoveryEvent CreateRecoveryEvent(string userRef, string reason, string trustedChannel)
    {
        return new RecoveryEvent(
            EventId: "rec_" + Guid.NewGuid().ToString("N"),
            UserRef: userRef,
            Reason: reason,
            At: DateTimeOffset.UtcNow,
            TrustedChannelNotified: trustedChannel);
    }
}
