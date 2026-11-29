using System.Security.Cryptography;
using System.Text;
using PayVouch.Providers.Privy;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>PV-51: Privy webhook (Svix) signature verification tests.</summary>
public class PrivyWebhookVerifierTests
{
    private static readonly string Secret = "whsec_" + Convert.ToBase64String(Encoding.UTF8.GetBytes("test-secret-key-32bytes-padding!!"));

    private static (byte[] Body, string Id, string Ts, string Sig) Sign(byte[] body, string? secret = null, long? ts = null)
    {
        secret ??= Secret;
        var id = "msg_test123";
        var timestamp = (ts ?? DateTimeOffset.UtcNow.ToUnixTimeSeconds()).ToString(System.Globalization.CultureInfo.InvariantCulture);
        var key = Convert.FromBase64String(secret["whsec_".Length..]);
        var signedContent = Encoding.UTF8.GetBytes($"{id}.{timestamp}.").Concat(body).ToArray();
        var sig = Convert.ToBase64String(HMACSHA256.HashData(key, signedContent));
        return (body, id, timestamp, $"v1,{sig}");
    }

    [Fact]
    public void Valid_signature_verifies()
    {
        var body = Encoding.UTF8.GetBytes("""{"type":"transaction.confirmed"}""");
        var (b, id, ts, sig) = Sign(body);
        Assert.True(PrivyWebhookVerifier.Verify(b, id, ts, sig, Secret));
    }

    [Fact]
    public void Tampered_body_fails()
    {
        var body = Encoding.UTF8.GetBytes("""{"type":"transaction.confirmed"}""");
        var (b, id, ts, sig) = Sign(body);
        var tampered = Encoding.UTF8.GetBytes("""{"type":"transaction.failed"}""");
        Assert.False(PrivyWebhookVerifier.Verify(tampered, id, ts, sig, Secret));
    }

    [Fact]
    public void Wrong_secret_fails()
    {
        var body = Encoding.UTF8.GetBytes("{}" );
        var (b, id, ts, sig) = Sign(body);
        var other = "whsec_" + Convert.ToBase64String(Encoding.UTF8.GetBytes("different-secret-key-32bytes!!"));
        Assert.False(PrivyWebhookVerifier.Verify(b, id, ts, sig, other));
    }

    [Fact]
    public void Stale_timestamp_fails()
    {
        var body = Encoding.UTF8.GetBytes("{}");
        var old = DateTimeOffset.UtcNow.ToUnixTimeSeconds() - 3600;
        var (b, id, ts, sig) = Sign(body, ts: old);
        Assert.False(PrivyWebhookVerifier.Verify(b, id, ts, sig, Secret));
    }

    [Fact]
    public void Multiple_signatures_any_match()
    {
        var body = Encoding.UTF8.GetBytes("{}");
        var (b, id, ts, sig) = Sign(body);
        var multi = $"v1,invalidsig== {sig} v1,anothersig==";
        Assert.True(PrivyWebhookVerifier.Verify(b, id, ts, multi, Secret));
    }

    [Fact]
    public void Missing_headers_fail()
    {
        Assert.False(PrivyWebhookVerifier.Verify([], "", "", "", Secret));
        Assert.False(PrivyWebhookVerifier.Verify([], "id", "ts", "", Secret));
    }
}
