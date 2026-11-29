using PayVouch.Core.Payee;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P4.2-S3-U/I/S: payee verification.</summary>
public class PayeeVerificationTests
{
    private sealed class FakeNameEnquiry : INameEnquiryAdapter
    {
        public bool Available { get; set; } = true;
        public string AccountName { get; set; } = "John Doe";
        public Task<NameEnquiryResult> EnquireAsync(string accountNumber, string? bankCode, CancellationToken cancellationToken = default) =>
            Task.FromResult(new NameEnquiryResult(AccountName, Available));
    }

    [Fact]
    public async Task Result_mapping()
    {
        var adapter = new FakeNameEnquiry { AccountName = "John Doe" };
        var result = await PayeeVerifier.VerifyAsync(adapter, "123", null, "John Doe");
        Assert.Equal(PayeeVerificationKind.Match, result.Kind);

        adapter.AccountName = "Jane Smith";
        var mismatch = await PayeeVerifier.VerifyAsync(adapter, "123", null, "John Doe");
        Assert.Equal(PayeeVerificationKind.NoMatch, mismatch.Kind);
    }

    [Fact]
    public async Task Adapter_unavailable()
    {
        var adapter = new FakeNameEnquiry { Available = false };
        var result = await PayeeVerifier.VerifyAsync(adapter, "123", null, "John Doe");
        Assert.Equal(PayeeVerificationKind.Unavailable, result.Kind);
        // Unavailable is not a match.
        Assert.NotEqual(PayeeVerificationKind.Match, result.Kind);
    }

    [Fact]
    public void Cooling_period_for_changed_details()
    {
        var lastChange = DateTimeOffset.UtcNow.AddHours(-1);
        var now = DateTimeOffset.UtcNow;
        Assert.False(PayeeVerifier.CanChangePayee(lastChange, now, TimeSpan.FromHours(24)));
        Assert.True(PayeeVerifier.CanChangePayee(lastChange.AddHours(-24), now, TimeSpan.FromHours(24)));
    }

    [Fact]
    public async Task Verify_a_test_payee_smoke()
    {
        var adapter = new FakeNameEnquiry { AccountName = "John Doe" };
        var result = await PayeeVerifier.VerifyAsync(adapter, "123", null, "John Doe");
        Assert.Equal(PayeeVerificationKind.Match, result.Kind);
    }
}
