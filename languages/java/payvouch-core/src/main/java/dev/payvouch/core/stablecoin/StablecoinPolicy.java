package dev.payvouch.core.stablecoin;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Stablecoin risk policy (PV-52). Allows or refuses a stablecoin using issuer,
 * network, freeze capability, peg deviation and jurisdiction inputs. No investment judgement.
 */
public final class StablecoinPolicy {
    private static final Duration FEED_STALE = Duration.ofMinutes(5);
    private static final BigDecimal PEG_DEVIATION_LIMIT = new BigDecimal("0.05");
    private static final BigDecimal PEG_REFERENCE = BigDecimal.ONE;

    private StablecoinPolicy() { }

    /** Default allow-list. */
    public static List<StablecoinEntry> defaultAllowList() {
        Instant review = Instant.now().plus(Duration.ofDays(365));
        return List.of(
                new StablecoinEntry("USDC", "Circle", "ethereum", true, review, true),
                new StablecoinEntry("USDT", "Tether", "ethereum", true, review, true),
                new StablecoinEntry("DAI", "MakerDAO", "ethereum", false, review, true));
    }

    /** Checks if a stablecoin is allowed based on policy. */
    public static boolean isAllowed(String asset, StablecoinEntry entry, PriceFeed priceFeed,
                                    StatusFeed statusFeed, Instant now) {
        if (entry == null || !entry.allowed()) return false;
        if (now.isAfter(entry.reviewDate())) return false; // review expired

        // Check price feed staleness.
        if (priceFeed == null || now.isAfter(priceFeed.timestamp().plus(FEED_STALE))) return false;

        // Check peg deviation.
        if (priceFeed.priceUsd().subtract(PEG_REFERENCE).abs().compareTo(PEG_DEVIATION_LIMIT) > 0) return false;

        // Check status feed.
        if (statusFeed == null || now.isAfter(statusFeed.timestamp().plus(FEED_STALE))) return false;
        if (!"ACTIVE".equals(statusFeed.status())) return false;

        return true;
    }

    /** Determines if acceptance should pause automatically. */
    public static boolean shouldPause(String asset, PriceFeed priceFeed, StatusFeed statusFeed, Instant now) {
        if (priceFeed == null || now.isAfter(priceFeed.timestamp().plus(FEED_STALE))) return true; // stale feed
        if (priceFeed.priceUsd().subtract(PEG_REFERENCE).abs().compareTo(PEG_DEVIATION_LIMIT) > 0) return true; // depeg
        if (statusFeed == null || now.isAfter(statusFeed.timestamp().plus(FEED_STALE))) return true; // stale status
        if (!"ACTIVE".equals(statusFeed.status())) return true; // paused/depegged
        return false;
    }
}
