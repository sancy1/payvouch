namespace PayVouch.Core.Devices;

/// <summary>A device payment intent created by server.</summary>
public sealed record DeviceIntent(
    string IntentId,
    string DeviceId,
    long AmountMinor,
    string Currency,
    string PayeeRef,
    string SessionId,
    DateTimeOffset CreatedAt,
    bool Attested);

/// <summary>Platform attestation result.</summary>
public sealed record AttestationResult(bool Attested, string Platform, string? Reason);

/// <summary>
/// Mobile and terminal integration (PV-26). Secure server-side contracts for mobile
/// apps and certified point-of-sale terminals: device identity, session binding and
/// amount confirmation. No card-reading kernel.
/// </summary>
public static class DeviceIntegration
{
    /// <summary>Creates a server-side intent. Client cannot modify amount, payee or outcome.</summary>
    public static DeviceIntent CreateIntent(string deviceId, long amountMinor, string currency, string payeeRef, string sessionId, DateTimeOffset now)
    {
        return new DeviceIntent(
            IntentId: "intent_" + Guid.NewGuid().ToString("N"),
            DeviceId: deviceId,
            AmountMinor: amountMinor,
            Currency: currency,
            PayeeRef: payeeRef,
            SessionId: sessionId,
            CreatedAt: now,
            Attested: false);
    }

    /// <summary>Verifies platform attestation.</summary>
    public static AttestationResult VerifyAttestation(string deviceId, string platform, string? attestationToken)
    {
        if (string.IsNullOrEmpty(attestationToken))
            return new AttestationResult(false, platform, "missing token");
        // Simplified: token must match device ID hash.
        var expected = Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(
            System.Text.Encoding.UTF8.GetBytes(deviceId + platform))).ToLowerInvariant();
        if (attestationToken != expected)
            return new AttestationResult(false, platform, "invalid token");
        return new AttestationResult(true, platform, null);
    }

    /// <summary>Confirms amount on device. Modified client cannot change amount.</summary>
    public static bool ConfirmAmount(DeviceIntent intent, long confirmedAmountMinor)
    {
        return intent.AmountMinor == confirmedAmountMinor;
    }
}
