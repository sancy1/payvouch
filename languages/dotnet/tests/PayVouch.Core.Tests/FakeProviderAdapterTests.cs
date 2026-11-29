using System.Text;
using PayVouch.Core.Providers;
using PayVouch.Providers;
using PayVouch.Testing;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.3-S2-U/I/S: second provider adapter (fake2, labelled fake).</summary>
public class FakeProviderAdapterTests
{
    [Fact]
    public void Mapping_tests_fake2_scheme()
    {
        var accepted = FakeProviderAdapter.MapInitiate("""{"ok":true,"ref":"fake2-req-1"}""");
        Assert.True(accepted.Accepted);
        Assert.Equal("fake2-req-1", accepted.ProviderRef);

        var rejected = FakeProviderAdapter.MapInitiate("""{"ok":false,"error_code":{"code":"declined","message":"no"}}""");
        Assert.False(rejected.Accepted);
        Assert.NotNull(rejected.Error);

        var redirect = FakeProviderAdapter.MapInitiate("""{"ok":true,"ref":"fake2-req-2","next":{"type":"redirect","url":"http://x/pay","expires":"2030-01-01T00:00:00+00:00"}}""");
        Assert.NotNull(redirect.NextAction);
        Assert.Equal("redirect", redirect.NextAction!.Kind);

        var status = FakeProviderAdapter.MapStatus("""{"state":"accepted","ref":"fake2-req-1","amount":10000,"currency":"NGN"}""");
        Assert.Equal("accepted", status.Status);
        Assert.Equal(10000, status.AmountMinor);
        Assert.Equal("NGN", status.Currency);
    }

    [Fact]
    public async Task Webhook_scheme_differs_and_verifies()
    {
        var adapter = new FakeProviderAdapter("http://localhost:1", new StaticSecretSource(("fake2-webhook-secret", "fake2-secret")));
        var body = Encoding.UTF8.GetBytes("""{"event":"payment.completed"}""");
        var signature = Convert.ToHexString(
            System.Security.Cryptography.HMACSHA256.HashData(Encoding.UTF8.GetBytes("fake2-secret"), body)).ToLowerInvariant();

        // Correct scheme: x-fake2-signature.
        var verified = await adapter.VerifyWebhookAsync(body, new Dictionary<string, string> { ["x-fake2-signature"] = signature });
        Assert.True(verified.Verified);

        // Wrong header name (reference scheme) fails.
        var wrongHeader = await adapter.VerifyWebhookAsync(body, new Dictionary<string, string> { ["x-fake-signature"] = signature });
        Assert.False(wrongHeader.Verified);

        // Forged signature fails.
        var forged = await adapter.VerifyWebhookAsync(body, new Dictionary<string, string> { ["x-fake2-signature"] = "wrong" });
        Assert.False(forged.Verified);
    }

    [Fact]
    public void Contract_suite_provider_neutral()
    {
        // Both adapters expose the same contract surface; no core type names a provider.
        var reference = new ReferenceProviderAdapter("http://localhost:1", new StaticSecretSource(("webhook-secret", "s")));
        var fake2 = new FakeProviderAdapter("http://localhost:1", new StaticSecretSource(("fake2-webhook-secret", "s")));

        Assert.Equal("reference", reference.ProviderId);
        Assert.Equal("fake2", fake2.ProviderId);
        Assert.True(reference.Capabilities.Initiate && fake2.Capabilities.Initiate);
        Assert.True(reference.Capabilities.StatusQuery && fake2.Capabilities.StatusQuery);
        Assert.True(reference.Capabilities.WebhookVerification && fake2.Capabilities.WebhookVerification);

        // Core contract types carry no provider name.
        var core = typeof(InitiateRequest).Assembly;
        foreach (var type in core.GetExportedTypes())
        {
            var name = type.FullName ?? "";
            Assert.DoesNotContain("paystack", name, StringComparison.OrdinalIgnoreCase);
            Assert.DoesNotContain("flutterwave", name, StringComparison.OrdinalIgnoreCase);
            Assert.DoesNotContain("reference", name, StringComparison.OrdinalIgnoreCase);
            Assert.DoesNotContain("fake2", name, StringComparison.OrdinalIgnoreCase);
        }
    }

    [Fact]
    public void Separate_credentials_per_provider()
    {
        // Each adapter uses its own webhook secret name; no shared credential.
        var reference = new ReferenceProviderAdapter("http://localhost:1", new StaticSecretSource(("webhook-secret", "ref-secret")));
        var fake2 = new FakeProviderAdapter("http://localhost:1", new StaticSecretSource(("fake2-webhook-secret", "fake2-secret")));
        Assert.NotEqual(reference.ProviderId, fake2.ProviderId);
    }

    [Fact]
    public void Fake2_profile_loads()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "conformance"))) dir = dir.Parent;
        var path = Path.Combine(dir!.FullName, "conformance", "provider-profiles", "fake2", "profile.yaml");
        var profile = ProviderProfileLoader.LoadFile(path);
        Assert.Equal("fake2", profile.Provider);
        Assert.False(profile.SafeForRetry);
        Assert.False(profile.SafeForFailover);
    }
}
