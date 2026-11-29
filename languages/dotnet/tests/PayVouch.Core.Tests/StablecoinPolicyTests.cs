using PayVouch.Core.Stablecoin;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P6.3-S1-U/I/S: stablecoin risk policy.</summary>
public class StablecoinPolicyTests
{
    private static StablecoinEntry Entry() => new("USDC", "Circle", "ethereum", true, DateTimeOffset.UtcNow.AddDays(365), true);

    [Fact]
    public void Thresholds()
    {
        var now = DateTimeOffset.UtcNow;
        var entry = Entry();
        var price = new PriceFeed("USDC", 1.0m, now);
        var status = new StatusFeed("USDC", "ACTIVE", now);

        Assert.True(StablecoinPolicy.IsAllowed("USDC", entry, price, status, now));

        // Depeg >5%.
        var depeg = new PriceFeed("USDC", 0.90m, now);
        Assert.False(StablecoinPolicy.IsAllowed("USDC", entry, depeg, status, now));

        // Stale feed.
        var stale = new PriceFeed("USDC", 1.0m, now.AddMinutes(-10));
        Assert.False(StablecoinPolicy.IsAllowed("USDC", entry, stale, status, now));

        // Paused status.
        var paused = new StatusFeed("USDC", "PAUSED", now);
        Assert.False(StablecoinPolicy.IsAllowed("USDC", entry, price, paused, now));
    }

    [Fact]
    public void Feed_outage()
    {
        var now = DateTimeOffset.UtcNow;
        // No feeds: pause.
        Assert.True(StablecoinPolicy.ShouldPause("USDC", null, null, now));

        // Stale feeds: pause.
        var stalePrice = new PriceFeed("USDC", 1.0m, now.AddMinutes(-10));
        var staleStatus = new StatusFeed("USDC", "ACTIVE", now.AddMinutes(-10));
        Assert.True(StablecoinPolicy.ShouldPause("USDC", stalePrice, staleStatus, now));
    }

    [Fact]
    public void Simulate_depeg_smoke()
    {
        var now = DateTimeOffset.UtcNow;
        var entry = Entry();
        var depeg = new PriceFeed("USDC", 0.80m, now); // 20% depeg
        var status = new StatusFeed("USDC", "DEPEGGED", now);

        Assert.False(StablecoinPolicy.IsAllowed("USDC", entry, depeg, status, now));
        Assert.True(StablecoinPolicy.ShouldPause("USDC", depeg, status, now));
    }
}
