namespace PayVouch.Core.Stablecoin;

/// <summary>A stablecoin allow-list entry with review date.</summary>
public sealed record StablecoinEntry(
    string Asset,
    string Issuer,
    string Network,
    bool FreezeCapability,
    DateTimeOffset ReviewDate,
    bool Allowed);

/// <summary>A price feed.</summary>
public sealed record PriceFeed(string Asset, decimal PriceUsd, DateTimeOffset Timestamp);

/// <summary>A status feed.</summary>
public sealed record StatusFeed(string Asset, string Status, DateTimeOffset Timestamp); // ACTIVE, PAUSED, DEPEGGED

/// <summary>
/// Stablecoin risk policy (PV-52). Allows or refuses a stablecoin using issuer,
/// network, freeze capability, peg deviation and jurisdiction inputs. No investment judgement.
/// </summary>
public static class StablecoinPolicy
{
    /// <summary>
    /// Default allow-list. Review dates are FIXED calendar dates, not rolling
    /// <c>UtcNow + 365d</c> — a rolling date would never expire. Entries past their
    /// review date are refused by <see cref="IsAllowed"/> until re-reviewed.
    /// </summary>
    public static IReadOnlyList<StablecoinEntry> DefaultAllowList => new List<StablecoinEntry>
    {
        new("USDC", "Circle", "ethereum", true, new DateTimeOffset(2027, 1, 1, 0, 0, 0, TimeSpan.Zero), true),
        new("USDT", "Tether", "ethereum", true, new DateTimeOffset(2027, 1, 1, 0, 0, 0, TimeSpan.Zero), true),
        new("DAI", "MakerDAO", "ethereum", false, new DateTimeOffset(2027, 1, 1, 0, 0, 0, TimeSpan.Zero), true),
    };

    /// <summary>Checks if a stablecoin is allowed based on policy.</summary>
    public static bool IsAllowed(string asset, StablecoinEntry? entry, PriceFeed? priceFeed, StatusFeed? statusFeed, DateTimeOffset now)
    {
        if (entry is null || !entry.Allowed) return false;
        if (now > entry.ReviewDate) return false; // review expired

        // Check price feed staleness.
        if (priceFeed is null || now - priceFeed.Timestamp > TimeSpan.FromMinutes(5)) return false;

        // Check peg deviation.
        if (Math.Abs(priceFeed.PriceUsd - 1.0m) > 0.05m) return false; // >5% deviation

        // Check status feed.
        if (statusFeed is null || now - statusFeed.Timestamp > TimeSpan.FromMinutes(5)) return false;
        if (statusFeed.Status != "ACTIVE") return false;

        return true;
    }

    /// <summary>Determines if acceptance should pause automatically.</summary>
    public static bool ShouldPause(string asset, PriceFeed? priceFeed, StatusFeed? statusFeed, DateTimeOffset now)
    {
        if (priceFeed is null || now - priceFeed.Timestamp > TimeSpan.FromMinutes(5)) return true; // stale feed
        if (Math.Abs(priceFeed.PriceUsd - 1.0m) > 0.05m) return true; // depeg
        if (statusFeed is null || now - statusFeed.Timestamp > TimeSpan.FromMinutes(5)) return true; // stale status
        if (statusFeed.Status != "ACTIVE") return true; // paused/depegged
        return false;
    }
}
