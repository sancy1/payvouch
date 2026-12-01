package dev.payvouch.core.stablecoin;

import java.math.BigDecimal;
import java.time.Instant;

/** A stablecoin allow-list entry with review date. */
public record StablecoinEntry(
        String asset,
        String issuer,
        String network,
        boolean freezeCapability,
        Instant reviewDate,
        boolean allowed) { }
