package dev.payvouch.core.stablecoin;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** T-P6.3-S1-U/I/S: stablecoin risk policy (ported from dotnet StablecoinPolicyTests). */
class StablecoinPolicyTest {

    private static StablecoinEntry entry() {
        return new StablecoinEntry("USDC", "Circle", "ethereum", true,
                Instant.now().plus(Duration.ofDays(365)), true);
    }

    @Test
    void thresholds() {
        Instant now = Instant.now();
        StablecoinEntry entry = entry();
        PriceFeed price = new PriceFeed("USDC", BigDecimal.ONE, now);
        StatusFeed status = new StatusFeed("USDC", "ACTIVE", now);

        assertTrue(StablecoinPolicy.isAllowed("USDC", entry, price, status, now));

        PriceFeed depeg = new PriceFeed("USDC", new BigDecimal("0.90"), now);
        assertFalse(StablecoinPolicy.isAllowed("USDC", entry, depeg, status, now));

        PriceFeed stale = new PriceFeed("USDC", BigDecimal.ONE, now.minus(Duration.ofMinutes(10)));
        assertFalse(StablecoinPolicy.isAllowed("USDC", entry, stale, status, now));

        StatusFeed paused = new StatusFeed("USDC", "PAUSED", now);
        assertFalse(StablecoinPolicy.isAllowed("USDC", entry, price, paused, now));
    }

    @Test
    void feedOutage() {
        Instant now = Instant.now();
        assertTrue(StablecoinPolicy.shouldPause("USDC", null, null, now));

        PriceFeed stalePrice = new PriceFeed("USDC", BigDecimal.ONE, now.minus(Duration.ofMinutes(10)));
        StatusFeed staleStatus = new StatusFeed("USDC", "ACTIVE", now.minus(Duration.ofMinutes(10)));
        assertTrue(StablecoinPolicy.shouldPause("USDC", stalePrice, staleStatus, now));
    }

    @Test
    void simulateDepegSmoke() {
        Instant now = Instant.now();
        StablecoinEntry entry = entry();
        PriceFeed depeg = new PriceFeed("USDC", new BigDecimal("0.80"), now);
        StatusFeed status = new StatusFeed("USDC", "DEPEGGED", now);

        assertFalse(StablecoinPolicy.isAllowed("USDC", entry, depeg, status, now));
        assertTrue(StablecoinPolicy.shouldPause("USDC", depeg, status, now));
    }
}
