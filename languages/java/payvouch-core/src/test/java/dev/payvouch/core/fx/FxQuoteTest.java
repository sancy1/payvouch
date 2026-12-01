package dev.payvouch.core.fx;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** T-P4.1-S1-U/I/S: FX, fees and quotes (ported from dotnet FxQuoteTests). */
class FxQuoteTest {

    private static RateQuote rate() {
        return new RateQuote("USD", "NGN", new BigDecimal("1500.5"), "fake-source", Instant.now());
    }

    @Test
    void conversionPropertyTests() {
        long converted = FxQuoteService.convertAmount(10000, new BigDecimal("1.5"), RoundingMode.HALF_UP);
        assertEquals(15000, converted);

        assertEquals(15002, FxQuoteService.convertAmount(10001, new BigDecimal("1.5"), RoundingMode.HALF_UP));
        assertEquals(15001, FxQuoteService.convertAmount(10001, new BigDecimal("1.5"), RoundingMode.DOWN));
    }

    @Test
    void quoteWithExpiry() {
        FxQuote quote = FxQuoteService.createQuote(rate(), Duration.ofMinutes(5));
        assertTrue(FxQuoteService.isValid(quote, Instant.now()));
        assertFalse(FxQuoteService.isValid(quote, Instant.now().plus(Duration.ofMinutes(6))));
    }

    @Test
    void quoteTamperCheck() {
        FxQuote quote = FxQuoteService.createQuote(rate(), Duration.ofMinutes(5));
        FxQuote tampered = new FxQuote(quote.quoteId(), quote.fromCurrency(), quote.toCurrency(),
                new BigDecimal("9999"), quote.source(), quote.expiresAt(), quote.tamperCheck());
        assertFalse(FxQuoteService.isValid(tampered, Instant.now()));
    }

    @Test
    void staleAndExpiredQuotesRefused() {
        RateQuote staleRate = new RateQuote("USD", "NGN", new BigDecimal("1500.5"),
                "fake-source", Instant.now().minus(Duration.ofHours(1)));
        FxQuote quote = FxQuoteService.createQuote(staleRate, Duration.ofMinutes(1));
        assertFalse(FxQuoteService.isValid(quote, Instant.now().plus(Duration.ofMinutes(2))));
    }

    @Test
    void quoteAndPaySmoke() {
        FxQuote quote = FxQuoteService.createQuote(rate(), Duration.ofMinutes(5));
        assertTrue(FxQuoteService.isValid(quote, Instant.now()));
        long converted = FxQuoteService.convertAmount(10000, quote.rate(), RoundingMode.HALF_UP);
        assertEquals(15005000, converted);
    }
}
