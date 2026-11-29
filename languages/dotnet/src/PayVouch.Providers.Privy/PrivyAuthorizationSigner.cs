using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace PayVouch.Providers.Privy;

/// <summary>
/// PV-51: Privy authorization signature (privy-authorization-signature header).
/// Signs requests with ECDSA P-256/SHA256 over the RFC 8785-canonicalized payload:
/// {version:1, method, url, body, headers:{privy-app-id, ...}}.
/// Spec: https://docs.privy.io/controls/authorization-keys/using-owners/sign/direct-implementation
/// (read 2026-11-29). Signature is base64(DER). Multiple signers are comma-delimited.
/// </summary>
public sealed class PrivyAuthorizationSigner : IDisposable
{
    private readonly ECDsa _key;

    /// <summary>Creates a signer from a P-256 private key (SEC1 or PKCS8 PEM, or raw base64).</summary>
    public PrivyAuthorizationSigner(ECDsa key)
    {
        if (key.KeySize != 256) throw new ArgumentException("Privy authorization keys must be P-256.", nameof(key));
        _key = key;
    }

    public static PrivyAuthorizationSigner FromPem(string pem)
    {
        var key = ECDsa.Create();
        key.ImportFromPem(pem);
        return new PrivyAuthorizationSigner(key);
    }

    /// <summary>Creates a signer from a base64-encoded PKCS8 private key.</summary>
    public static PrivyAuthorizationSigner FromPkcs8Base64(string base64)
    {
        var key = ECDsa.Create();
        key.ImportPkcs8PrivateKey(Convert.FromBase64String(base64), out _);
        return new PrivyAuthorizationSigner(key);
    }

    /// <summary>
    /// Produces the privy-authorization-signature header value for a request.
    /// </summary>
    /// <param name="method">HTTP method (POST/PUT/PATCH/DELETE).</param>
    /// <param name="url">Full request URL, no trailing slash.</param>
    /// <param name="body">Request body as JSON (will be canonicalized).</param>
    /// <param name="appId">Privy app ID (privy-app-id header).</param>
    /// <param name="idempotencyKey">Optional privy-idempotency-key header value.</param>
    /// <param name="requestExpiry">Optional privy-request-expiry header value.</param>
    public string Sign(string method, string url, JsonElement body, string appId,
        string? idempotencyKey = null, string? requestExpiry = null)
    {
        var headers = new Dictionary<string, string> { ["privy-app-id"] = appId };
        if (idempotencyKey is not null) headers["privy-idempotency-key"] = idempotencyKey;
        if (requestExpiry is not null) headers["privy-request-expiry"] = requestExpiry;

        var payload = new Dictionary<string, object>
        {
            ["version"] = 1,
            ["method"] = method,
            ["url"] = url,
            ["body"] = body,
            ["headers"] = headers,
        };

        // Serialize then re-parse so CanonicalJson sees a JsonElement tree.
        var payloadJson = JsonSerializer.SerializeToElement(payload);
        var canonical = CanonicalJson.Canonicalize(payloadJson);
        var signature = _key.SignData(Encoding.UTF8.GetBytes(canonical),
            HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence);
        return Convert.ToBase64String(signature);
    }

    /// <summary>
    /// Loads signers from PRIVY_AUTH_PRIVATE_KEY_PKCS8 (comma-separated base64 PKCS8 keys,
    /// one per quorum member). Returns null when unset. Keys are secrets — env only, never code.
    /// </summary>
    public static IReadOnlyList<PrivyAuthorizationSigner>? FromEnvironment()
    {
        var raw = Environment.GetEnvironmentVariable("PRIVY_AUTH_PRIVATE_KEY_PKCS8");
        if (string.IsNullOrWhiteSpace(raw)) return null;
        return raw.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
            .Select(FromPkcs8Base64)
            .ToArray();
    }

    public void Dispose() => _key.Dispose();
}
