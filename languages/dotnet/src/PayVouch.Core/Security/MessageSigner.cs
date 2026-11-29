using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace PayVouch.Core.Security;

/// <summary>A signed PayVouch message with nonce and timestamp.</summary>
public sealed record SignedMessage(
    string Nonce,
    long TimestampUnixMs,
    string PayloadJson,
    string Signature);

/// <summary>
/// Canonical form with nonce and timestamp for PayVouch's own messages (PV-37).
/// Provider webhooks keep the provider's own scheme (constraint).
/// </summary>
public static class MessageSigner
{
    /// <summary>Builds the canonical form: sorted-key JSON of {nonce, timestamp, payload}.</summary>
    public static string Canonical(string nonce, long timestampUnixMs, string payloadJson)
    {
        var node = new JsonObject
        {
            ["nonce"] = nonce,
            ["payload"] = JsonNode.Parse(payloadJson),
            ["timestamp"] = timestampUnixMs,
        };
        return Canonicalize(node);
    }

    private static string Canonicalize(JsonNode? node)
    {
        // Sort object keys recursively for a stable canonical form.
        if (node is JsonObject obj)
        {
            var sorted = new JsonObject();
            foreach (var kv in obj.OrderBy(k => k.Key, StringComparer.Ordinal))
                sorted[kv.Key] = kv.Value is null ? null : JsonNode.Parse(Canonicalize(kv.Value));
            return sorted.ToJsonString();
        }
        if (node is JsonArray arr)
            return $"[{string.Join(",", arr.Select(Canonicalize))}]";
        return node?.ToJsonString() ?? "null";
    }

    public static string Sign(string nonce, long timestampUnixMs, string payloadJson, byte[] key)
    {
        var canonical = Canonical(nonce, timestampUnixMs, payloadJson);
        using var hmac = new HMACSHA256(key);
        var hash = hmac.ComputeHash(Encoding.UTF8.GetBytes(canonical));
        return Convert.ToBase64String(hash);
    }

    public static SignedMessage Create(string payloadJson, byte[] key, string? nonce = null, long? timestampUnixMs = null)
    {
        nonce ??= Guid.NewGuid().ToString("N");
        timestampUnixMs ??= DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        var signature = Sign(nonce, timestampUnixMs.Value, payloadJson, key);
        return new SignedMessage(nonce, timestampUnixMs.Value, payloadJson, signature);
    }

    /// <summary>Verifies the signature. Returns false on alteration.</summary>
    public static bool Verify(SignedMessage message, byte[] key)
    {
        var expected = Sign(message.Nonce, message.TimestampUnixMs, message.PayloadJson, key);
        return CryptographicOperations.FixedTimeEquals(
            Encoding.UTF8.GetBytes(expected), Encoding.UTF8.GetBytes(message.Signature));
    }
}

/// <summary>Clock drift health check (PV-37). Compares local clock to a reference.</summary>
public static class ClockHealth
{
    public const long MaxSkewMs = 30_000; // 30 seconds

    public static bool IsHealthy(long localUnixMs, long referenceUnixMs) =>
        Math.Abs(localUnixMs - referenceUnixMs) <= MaxSkewMs;

    public static long SkewMs(long localUnixMs, long referenceUnixMs) => localUnixMs - referenceUnixMs;
}
