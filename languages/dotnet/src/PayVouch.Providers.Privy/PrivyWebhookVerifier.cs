using System.Security.Cryptography;
using System.Text;

namespace PayVouch.Providers.Privy;

/// <summary>
/// PV-51: Privy webhook signature verification. Privy uses Svix (Standard Webhooks):
/// signature = base64(HMAC-SHA256(key=base64decode(secret after "whsec_"),
///   msg="{svix-id}.{svix-timestamp}.{rawBody}")), compared constant-time against the
/// space-delimited "v1,&lt;sig&gt;" entries in svix-signature. Timestamp tolerance prevents replay.
/// Docs: https://docs.svix.com/receiving/verifying-payloads/how-manual (read 2026-11-29)
/// </summary>
public static class PrivyWebhookVerifier
{
    public const int DefaultToleranceSeconds = 300;

    /// <summary>Verifies a Privy webhook. Returns true only if signature AND timestamp are valid.</summary>
    public static bool Verify(
        byte[] rawBody,
        string svixId,
        string svixTimestamp,
        string svixSignature,
        string signingSecret,
        int toleranceSeconds = DefaultToleranceSeconds,
        long? nowUnixSeconds = null)
    {
        if (string.IsNullOrEmpty(svixId) || string.IsNullOrEmpty(svixTimestamp) ||
            string.IsNullOrEmpty(svixSignature) || string.IsNullOrEmpty(signingSecret))
            return false;

        // Timestamp tolerance (replay protection)
        if (!long.TryParse(svixTimestamp, out var ts))
            return false;
        var now = nowUnixSeconds ?? DateTimeOffset.UtcNow.ToUnixTimeSeconds();
        if (Math.Abs(now - ts) > toleranceSeconds)
            return false;

        // Secret: "whsec_&lt;base64&gt;" — use the base64 portion as HMAC key
        var secretPart = signingSecret.StartsWith("whsec_", StringComparison.Ordinal)
            ? signingSecret["whsec_".Length..]
            : signingSecret;
        byte[] key;
        try { key = Convert.FromBase64String(secretPart); }
        catch (FormatException) { return false; }

        var signedContent = Encoding.UTF8.GetBytes($"{svixId}.{svixTimestamp}.")
            .Concat(rawBody).ToArray();
        var expected = Convert.ToBase64String(HMACSHA256.HashData(key, signedContent));

        // svix-signature: space-delimited "v1,&lt;sig&gt;" entries; accept any match
        foreach (var entry in svixSignature.Split(' ', StringSplitOptions.RemoveEmptyEntries))
        {
            var comma = entry.IndexOf(',');
            if (comma < 0) continue;
            var version = entry[..comma];
            var sig = entry[(comma + 1)..];
            if (version != "v1") continue;
            if (CryptographicOperations.FixedTimeEquals(
                    Encoding.ASCII.GetBytes(expected), Encoding.ASCII.GetBytes(sig)))
                return true;
        }
        return false;
    }
}
