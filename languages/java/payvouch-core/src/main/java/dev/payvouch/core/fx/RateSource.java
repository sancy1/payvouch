package dev.payvouch.core.fx;

import java.util.concurrent.CompletableFuture;

/** Rate source interface. The library supplies no rates. */
public interface RateSource {
    CompletableFuture<RateQuote> getRate(String fromCurrency, String toCurrency);
}
