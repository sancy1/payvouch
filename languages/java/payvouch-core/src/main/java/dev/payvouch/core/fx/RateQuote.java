package dev.payvouch.core.fx;

import java.math.BigDecimal;
import java.time.Instant;

/** A rate quote from a source. */
public record RateQuote(String fromCurrency, String toCurrency, BigDecimal rate, String source, Instant at) { }
