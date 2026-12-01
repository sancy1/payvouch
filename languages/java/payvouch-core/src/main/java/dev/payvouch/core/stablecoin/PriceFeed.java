package dev.payvouch.core.stablecoin;

import java.math.BigDecimal;
import java.time.Instant;

/** A price feed. */
public record PriceFeed(String asset, BigDecimal priceUsd, Instant timestamp) { }
