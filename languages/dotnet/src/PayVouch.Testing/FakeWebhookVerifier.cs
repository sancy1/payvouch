using System.Security.Cryptography;
using System.Text;

namespace PayVouch.Testing;

/// <summary>Test webhook verifier: HMAC-SHA256 of the raw body with a test secret, constant-time compare.</summary>
public sealed class FakeWebhookVerifier : PayVouch.Core.Webhooks.IWebhookSignatureVerifier
{
    private readonly byte[] _secret;
    public const string SignatureHeader = "x-fake-signature";

    public FakeWebhookVerifier(string secret) => _secret = Encoding.UTF8.GetBytes(secret);

    public string Sign(ReadOnlyMemory<byte> rawBody)
    {
        var hash = HMACSHA256.HashData(_secret, rawBody.Span);
        return Convert.ToHexString(hash).ToLowerInvariant();
    }

    public bool Verify(ReadOnlyMemory<byte> rawBody, IReadOnlyDictionary<string, string> headers)
    {
        if (!headers.TryGetValue(SignatureHeader, out var provided)) return false;
        var expected = Sign(rawBody);
        var providedBytes = Encoding.UTF8.GetBytes(provided);
        var expectedBytes = Encoding.UTF8.GetBytes(expected);
        return providedBytes.Length == expectedBytes.Length && CryptographicOperations.FixedTimeEquals(providedBytes, expectedBytes);
    }
}
