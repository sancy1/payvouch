using PayVouch.Core.Intents;
using MoneyAmount = PayVouch.Core.Money.Money;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>Security audit 2026-11-29 fixes: F2 amount validation.</summary>
public class SecurityAuditFixTests
{
    private static readonly string[] Methods = ["card"];

    [Theory]
    [InlineData(0)]
    [InlineData(-1)]
    [InlineData(-5000)]
    public void Intent_rejects_non_positive_amount(long minorUnits)
    {
        Assert.Throws<ArgumentOutOfRangeException>(() => PaymentIntent.Create(
            Guid.NewGuid(), MoneyAmount.Of(minorUnits, "NGN"), "payer", "payee", "test", Methods));
    }

    [Fact]
    public void Intent_accepts_positive_amount()
    {
        var intent = PaymentIntent.Create(
            Guid.NewGuid(), MoneyAmount.Of(100, "NGN"), "payer", "payee", "test", Methods);
        Assert.Equal(100, intent.Amount.MinorUnits);
    }
}
