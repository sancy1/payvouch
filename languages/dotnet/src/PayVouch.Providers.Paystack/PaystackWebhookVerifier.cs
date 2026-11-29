using System.Security.Cryptography;
using System.Text;
using PayVouch.Core.Webhooks;

namespace PayVouch.Providers.Paystack;

/// <summary>
/// Verifies Paystack webhook signatures for the inbox pipeline: HMAC-SHA512 of the
/// raw body with the secret key, compared in constant time against x-paystack-signature.
/// </summary>
public sealed class PaystackWebhookVerifier : IWebhookSignatureVerifier
{
    private readonly byte[] _keyBytes;

    public PaystackWebhookVerifier(string secretKey)
    {
        if (string.IsNullOrEmpty(secretKey)) throw new ArgumentException("Secret key required.", nameof(secretKey));
        _keyBytes = Encoding.UTF8.GetBytes(secretKey);
    }

    public bool Verify(ReadOnlyMemory<byte> rawBody, IReadOnlyDictionary<string, string> headers)
    {
        if (!headers.TryGetValue("x-paystack-signature", out var signature) || string.IsNullOrEmpty(signature))
            return false;

        var computed = Convert.ToHexString(HMACSHA512.HashData(_keyBytes, rawBody.Span)).ToLowerInvariant();
        var computedBytes = Encoding.ASCII.GetBytes(computed);
        var providedBytes = Encoding.ASCII.GetBytes(signature.ToLowerInvariant());
        return computedBytes.Length == providedBytes.Length
            && CryptographicOperations.FixedTimeEquals(computedBytes, providedBytes);
    }
}
