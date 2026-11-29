using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using PayVouch.Providers.Privy;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>PV-51: Privy authorization signature (quorum co-signing) tests.</summary>
public class PrivyAuthorizationSignerTests
{
    private static PrivyAuthorizationSigner NewSigner(out ECDsa key)
    {
        key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        return new PrivyAuthorizationSigner(key);
    }

    [Fact]
    public void Sign_produces_valid_p256_der_signature()
    {
        using var signer = NewSigner(out var key);
        var body = JsonDocument.Parse("""{"method":"eth_signTransaction","params":{"transaction":{"to":"0xabc"}}}""").RootElement.Clone();
        var sig = signer.Sign("POST", "https://api.privy.io/v1/wallets/w1/rpc", body, "app_123");
        var sigBytes = Convert.FromBase64String(sig);

        // Rebuild the exact canonical payload and verify.
        var payload = new Dictionary<string, object>
        {
            ["version"] = 1,
            ["method"] = "POST",
            ["url"] = "https://api.privy.io/v1/wallets/w1/rpc",
            ["body"] = body,
            ["headers"] = new Dictionary<string, string> { ["privy-app-id"] = "app_123" },
        };
        var canonical = CanonicalJson.Canonicalize(JsonSerializer.SerializeToElement(payload));
        Assert.True(key.VerifyData(Encoding.UTF8.GetBytes(canonical), sigBytes,
            HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence));
    }

    [Fact]
    public void CanonicalJson_sorts_keys_and_minimizes()
    {
        var doc = JsonDocument.Parse("""{"b":1,"a":{"y":true,"x":"hi"}}""").RootElement;
        Assert.Equal("""{"a":{"x":"hi","y":true},"b":1}""", CanonicalJson.Canonicalize(doc));
    }

    [Fact]
    public void Sign_changes_with_body()
    {
        using var signer = NewSigner(out _);
        var body1 = JsonDocument.Parse("""{"a":1}""").RootElement.Clone();
        var body2 = JsonDocument.Parse("""{"a":2}""").RootElement.Clone();
        var url = "https://api.privy.io/v1/wallets/w1/rpc";
        Assert.NotEqual(
            signer.Sign("POST", url, body1, "app"),
            signer.Sign("POST", url, body2, "app"));
    }

    [Fact]
    public void Sign_changes_with_url()
    {
        using var signer = NewSigner(out _);
        var body = JsonDocument.Parse("""{"a":1}""").RootElement.Clone();
        Assert.NotEqual(
            signer.Sign("POST", "https://api.privy.io/v1/wallets/w1/rpc", body, "app"),
            signer.Sign("POST", "https://api.privy.io/v1/wallets/w2/rpc", body, "app"));
    }

    [Fact]
    public void Sign_includes_idempotency_key_in_payload()
    {
        using var signer = NewSigner(out var key);
        var body = JsonDocument.Parse("""{"a":1}""").RootElement.Clone();
        var url = "https://api.privy.io/v1/wallets/w1/rpc";
        var sig = signer.Sign("POST", url, body, "app", idempotencyKey: "idem-1");
        var sigBytes = Convert.FromBase64String(sig);

        var payload = new Dictionary<string, object>
        {
            ["version"] = 1,
            ["method"] = "POST",
            ["url"] = url,
            ["body"] = body,
            ["headers"] = new Dictionary<string, string>
            {
                ["privy-app-id"] = "app",
                ["privy-idempotency-key"] = "idem-1",
            },
        };
        var canonical = CanonicalJson.Canonicalize(JsonSerializer.SerializeToElement(payload));
        Assert.True(key.VerifyData(Encoding.UTF8.GetBytes(canonical), sigBytes,
            HashAlgorithmName.SHA256, DSASignatureFormat.Rfc3279DerSequence));
    }

    [Fact]
    public void Rejects_non_p256_key()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP384);
        Assert.Throws<ArgumentException>(() => new PrivyAuthorizationSigner(key));
    }
}
