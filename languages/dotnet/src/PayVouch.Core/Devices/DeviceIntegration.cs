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

    /// <summary>
    /// Creates an attestation token for a device+platform pair. The token is an
    /// HMAC-SHA256 over a length-prefixed <c>deviceId</c>/<c>platform</c> pair keyed with a server-side secret, so it
    /// cannot be forged without the key. The key must be provisioned out-of-band
    /// (e.g. KMS); it is never derived from public data.
    /// </summary>
    public static string CreateAttestationToken(string deviceId, string platform, byte[] attestationKey)
    {
        if (attestationKey.Length == 0) throw new ArgumentException("attestation key must not be empty", nameof(attestationKey));
        var canonical = $"{deviceId.Length}:{deviceId}{platform.Length}:{platform}";
        return Convert.ToHexString(System.Security.Cryptography.HMACSHA256.HashData(
            attestationKey, System.Text.Encoding.UTF8.GetBytes(canonical))).ToLowerInvariant();
    }

    /// <summary>
    /// Verifies platform attestation. The token must be an HMAC-SHA256 produced by
    /// <see cref="CreateAttestationToken"/> with the same server-side key. Comparison
    /// is constant-time. An unkeyed hash of public fields would be forgeable and is
    /// therefore not accepted.
    /// </summary>
    public static AttestationResult VerifyAttestation(string deviceId, string platform, string? attestationToken, byte[] attestationKey)
    {
        if (string.IsNullOrEmpty(attestationToken))
            return new AttestationResult(false, platform, "missing token");
        if (attestationKey.Length == 0)
            return new AttestationResult(false, platform, "no attestation key configured");
        var expected = CreateAttestationToken(deviceId, platform, attestationKey);
        var providedBytes = System.Text.Encoding.UTF8.GetBytes(attestationToken);
        var expectedBytes = System.Text.Encoding.UTF8.GetBytes(expected);
        if (providedBytes.Length != expectedBytes.Length ||
            !System.Security.Cryptography.CryptographicOperations.FixedTimeEquals(providedBytes, expectedBytes))
            return new AttestationResult(false, platform, "invalid token");
        return new AttestationResult(true, platform, null);
    }

    /// <summary>Confirms amount on device. Modified client cannot change amount.</summary>
    public static bool ConfirmAmount(DeviceIntent intent, long confirmedAmountMinor)
    {
        return intent.AmountMinor == confirmedAmountMinor;
    }
}
