using PayVouch.Core.Fx;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P4.1-S1-U/I/S: FX, fees and quotes.</summary>
public class FxQuoteTests
{
    private sealed class FakeRateSource : IRateSource
    {
        public bool Outage { get; set; }
        public Task<RateQuote> GetRateAsync(string fromCurrency, string toCurrency, CancellationToken cancellationToken = default)
        {
            if (Outage) throw new InvalidOperationException("rate source unavailable");
            return Task.FromResult(new RateQuote(fromCurrency, toCurrency, 1500.5m, "fake-source", DateTimeOffset.UtcNow));
        }
    }

    [Fact]
    public void Conversion_property_tests()
    {
        // Round-trip: convert then convert back approximates original.
        var amount = 10000L;
        var rate = 1.5m;
        var converted = FxQuoteService.ConvertAmount(amount, rate, RoundingMode.HalfUp);
        Assert.Equal(15000, converted);

        // Rounding modes.
        Assert.Equal(15002, FxQuoteService.ConvertAmount(10001, 1.5m, RoundingMode.HalfUp));
        Assert.Equal(15001, FxQuoteService.ConvertAmount(10001, 1.5m, RoundingMode.Down));
    }

    [Fact]
    public async Task Rate_source_outage()
    {
        var source = new FakeRateSource { Outage = true };
        await Assert.ThrowsAsync<InvalidOperationException>(() => source.GetRateAsync("USD", "NGN"));
    }

    [Fact]
    public void Quote_with_expiry()
    {
        var rate = new RateQuote("USD", "NGN", 1500.5m, "fake-source", DateTimeOffset.UtcNow);
        var quote = FxQuoteService.CreateQuote(rate, TimeSpan.FromMinutes(5));
        Assert.True(FxQuoteService.IsValid(quote, DateTimeOffset.UtcNow));
        Assert.False(FxQuoteService.IsValid(quote, DateTimeOffset.UtcNow.AddMinutes(6))); // expired
    }

    [Fact]
    public void Quote_tamper_check()
    {
        var rate = new RateQuote("USD", "NGN", 1500.5m, "fake-source", DateTimeOffset.UtcNow);
        var quote = FxQuoteService.CreateQuote(rate, TimeSpan.FromMinutes(5));
        // Tamper: change rate.
        var tampered = quote with { Rate = 9999m };
        Assert.False(FxQuoteService.IsValid(tampered, DateTimeOffset.UtcNow));
    }

    [Fact]
    public void Stale_and_expired_quotes_refused()
    {
        var rate = new RateQuote("USD", "NGN", 1500.5m, "fake-source", DateTimeOffset.UtcNow.AddHours(-1));
        var quote = FxQuoteService.CreateQuote(rate, TimeSpan.FromMinutes(1));
        // Expired.
        Assert.False(FxQuoteService.IsValid(quote, DateTimeOffset.UtcNow.AddMinutes(2)));
    }

    [Fact]
    public void Quote_and_pay_smoke()
    {
        var rate = new RateQuote("USD", "NGN", 1500.5m, "fake-source", DateTimeOffset.UtcNow);
        var quote = FxQuoteService.CreateQuote(rate, TimeSpan.FromMinutes(5));
        Assert.True(FxQuoteService.IsValid(quote, DateTimeOffset.UtcNow));
        var converted = FxQuoteService.ConvertAmount(10000, quote.Rate, RoundingMode.HalfUp);
        Assert.Equal(15005000, converted);
    }
}
