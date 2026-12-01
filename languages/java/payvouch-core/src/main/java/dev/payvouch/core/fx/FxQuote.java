package dev.payvouch.core.fx;

import java.math.BigDecimal;
import java.time.Instant;

/** A locked FX quote with expiry and tamper check. */
public record FxQuote(
        String quoteId,
        String fromCurrency,
        String toCurrency,
        BigDecimal rate,
        String source,
        Instant expiresAt,
        String tamperCheck) { }
