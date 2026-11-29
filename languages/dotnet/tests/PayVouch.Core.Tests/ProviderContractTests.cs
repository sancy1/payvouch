using PayVouch.Core.Providers;
using PayVouch.Providers;
using PayVouch.Testing;
using MoneyAmount = PayVouch.Core.Money.Money;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.4-S2-U/I/S: provider adapter contract and capability model.</summary>
public class ProviderContractTests
{
    private static string ProfilesDir()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "conformance"))) dir = dir.Parent;
        return Path.Combine(dir!.FullName, "conformance", "provider-profiles");
    }

    private static InitiateRequest Request(string reference = "req-1") => new(
        reference, MoneyAmount.Of(10000, "NGN"), "payer_1", "payee_1", "order-1", ["card"], null);

    [Fact]
    public async Task Fake_passes_the_contract_suite()
    {
        var fake = new FakeProvider();
        Assert.True(fake.Capabilities.Initiate);
        Assert.True(fake.Capabilities.StatusQuery);
        Assert.True(fake.Capabilities.WebhookVerification);

        var initiated = await fake.InitiateAsync(Request());
        Assert.True(initiated.Accepted);
        Assert.NotNull(initiated.ProviderRef);

        var status = await fake.QueryStatusAsync("req-1");
        Assert.Equal("accepted", status.Status);

        var webhook = await fake.VerifyWebhookAsync(
            System.Text.Encoding.UTF8.GetBytes("{}"),
            new Dictionary<string, string> { ["x-fake-signature"] = "valid" });
        Assert.True(webhook.Verified);
    }

    [Fact]
    public async Task Unsupported_operations_fail_before_any_network_call()
    {
        var fake = new FakeProvider();
        IProviderAdapter adapter = fake; // default interface methods require the interface type
        var before = fake.CallCount;
        await Assert.ThrowsAsync<NotSupportedException>(() => adapter.CaptureAsync("ref", MoneyAmount.Of(1, "NGN")));
        await Assert.ThrowsAsync<NotSupportedException>(() => adapter.RefundAsync("ref", MoneyAmount.Of(1, "NGN")));
        await Assert.ThrowsAsync<NotSupportedException>(() => adapter.AuthorizeAsync(Request()));
        await Assert.ThrowsAsync<NotSupportedException>(() => adapter.VoidAsync("ref"));
        Assert.Equal(before, fake.CallCount);
        Assert.False(fake.Capabilities.Capture);
        Assert.False(fake.Capabilities.Refund);
    }

    [Fact]
    public async Task Lost_response_is_unknown_never_failure()
    {
        var fake = new FakeProvider();
        fake.Script("req-lost", FakeBehaviour.AcceptThenLoseResponse);
        var result = await fake.InitiateAsync(Request("req-lost"));
        Assert.False(result.Accepted);
        Assert.Equal(ProviderErrorKind.Timeout, result.Error!.Kind);
    }

    [Fact]
    public void Capability_listing_smoke()
    {
        var fake = new FakeProvider();
        var caps = fake.Capabilities;
        Assert.True(caps.Initiate && caps.StatusQuery && caps.WebhookVerification);
        Assert.False(caps.Capture || caps.Refund || caps.Authorize || caps.Void);
    }

    [Fact]
    public void Paystack_profile_loads_with_honest_flags()
    {
        var profile = ProviderProfileLoader.LoadFile(Path.Combine(ProfilesDir(), "paystack", "profile.yaml"));
        Assert.Equal("paystack", profile.Provider);
        Assert.False(profile.SafeForRetry);
        Assert.False(profile.SafeForFailover);
        Assert.Equal(ProfileFactStatus.Documented, profile.Facts["initiate_idempotency"].Status);
        Assert.Equal(ProfileFactStatus.Probed, profile.Facts["not_found_conclusive"].Status);
    }

    [Fact]
    public void Error_taxonomy_mapping()
    {
        Assert.Equal(ProviderErrorKind.Authentication, ProviderError.FromProviderCode("auth_failed", "x").Kind);
        Assert.Equal(ProviderErrorKind.RateLimited, ProviderError.FromProviderCode("rate_limit_exceeded", "x").Kind);
        Assert.Equal(ProviderErrorKind.NotFound, ProviderError.FromProviderCode("reference_not_found", "x").Kind);
        Assert.Equal(ProviderErrorKind.Rejected, ProviderError.FromProviderCode("card_declined", "x").Kind);
        Assert.Equal(ProviderErrorKind.Unknown, ProviderError.FromProviderCode("something_else", "x").Kind);
        Assert.Equal(ProviderErrorKind.Unknown, ProviderError.FromProviderCode(null, "x").Kind);
    }
}
