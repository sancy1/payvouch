using PayVouch.Core.Auth;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.5-S1-U/I/S: transaction-bound authorisation.</summary>
public class TransactionAuthorizationTests
{
    private static AuthorizationBinding Binding(long amount = 10000, string currency = "NGN", string payee = "payee-1", string merchant = "merchant-1", string op = "op-1") =>
        new(amount, currency, payee, merchant, op);

    [Fact]
    public void Digest_and_replay()
    {
        var binding = Binding();
        var digest1 = TransactionAuthorization.ComputeDigest(binding);
        var digest2 = TransactionAuthorization.ComputeDigest(binding);
        Assert.Equal(digest1, digest2);

        // Different amount -> different digest.
        var digest3 = TransactionAuthorization.ComputeDigest(Binding(amount: 20000));
        Assert.NotEqual(digest1, digest3);
    }

    [Fact]
    public void Challenge_from_digest_and_nonce()
    {
        var challenge = TransactionAuthorization.CreateChallenge(Binding(), TimeSpan.FromMinutes(5));
        Assert.False(string.IsNullOrEmpty(challenge.Nonce));
        Assert.True(challenge.ExpiresAt > DateTimeOffset.UtcNow);
        Assert.Contains("10000", challenge.DisplayedText);
    }

    [Fact]
    public void No_approval_without_expiry()
    {
        var challenge = TransactionAuthorization.CreateChallenge(Binding(), TimeSpan.FromMinutes(5));
        var approval = TransactionAuthorization.Approve(challenge, TimeSpan.FromMinutes(10));
        Assert.True(approval.ExpiresAt > approval.ApprovedAt);
    }

    [Fact]
    public void Any_bound_field_change_invalidates_approval()
    {
        var binding = Binding();
        var challenge = TransactionAuthorization.CreateChallenge(binding, TimeSpan.FromMinutes(5));
        var approval = TransactionAuthorization.Approve(challenge, TimeSpan.FromMinutes(10));

        // Same binding: valid.
        Assert.True(TransactionAuthorization.VerifyBeforeExecution(approval, binding, DateTimeOffset.UtcNow));

        // Amount changed: invalid.
        Assert.False(TransactionAuthorization.VerifyBeforeExecution(approval, Binding(amount: 20000), DateTimeOffset.UtcNow));
        // Currency changed: invalid.
        Assert.False(TransactionAuthorization.VerifyBeforeExecution(approval, Binding(currency: "USD"), DateTimeOffset.UtcNow));
        // Payee changed: invalid.
        Assert.False(TransactionAuthorization.VerifyBeforeExecution(approval, Binding(payee: "payee-2"), DateTimeOffset.UtcNow));
        // Merchant changed: invalid.
        Assert.False(TransactionAuthorization.VerifyBeforeExecution(approval, Binding(merchant: "merchant-2"), DateTimeOffset.UtcNow));
        // Operation changed: invalid.
        Assert.False(TransactionAuthorization.VerifyBeforeExecution(approval, Binding(op: "op-2"), DateTimeOffset.UtcNow));
    }

    [Fact]
    public void Single_use_nonce()
    {
        var binding = Binding();
        var challenge = TransactionAuthorization.CreateChallenge(binding, TimeSpan.FromMinutes(5));
        var approval = TransactionAuthorization.Approve(challenge, TimeSpan.FromMinutes(10));

        // First use: valid.
        Assert.True(TransactionAuthorization.VerifyBeforeExecution(approval, binding, DateTimeOffset.UtcNow));
        // Mark used: second use invalid.
        var used = TransactionAuthorization.MarkUsed(approval);
        Assert.False(TransactionAuthorization.VerifyBeforeExecution(used, binding, DateTimeOffset.UtcNow));
    }

    [Fact]
    public void Expired_approval_rejected()
    {
        var binding = Binding();
        var challenge = TransactionAuthorization.CreateChallenge(binding, TimeSpan.FromMinutes(5));
        var approval = TransactionAuthorization.Approve(challenge, TimeSpan.FromMinutes(1));
        var future = DateTimeOffset.UtcNow.AddMinutes(2);
        Assert.False(TransactionAuthorization.VerifyBeforeExecution(approval, binding, future));
    }

    [Fact]
    public void Approve_and_execute_smoke()
    {
        var binding = Binding();
        var challenge = TransactionAuthorization.CreateChallenge(binding, TimeSpan.FromMinutes(5));
        var approval = TransactionAuthorization.Approve(challenge, TimeSpan.FromMinutes(10));
        Assert.True(TransactionAuthorization.VerifyBeforeExecution(approval, binding, DateTimeOffset.UtcNow));
    }
}
