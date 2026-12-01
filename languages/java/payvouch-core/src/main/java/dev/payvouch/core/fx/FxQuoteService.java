package dev.payvouch.core.fx;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.UUID;

/**
 * FX, fees and quotes (PV-17). Locks a quoted rate, source and expiry to the intent
 * and records fees and conversion rounding explicitly. The library supplies no rates.
 */
public final class FxQuoteService {
    private static final DateTimeFormatter O_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSSxxx").withZone(ZoneOffset.UTC);

    private FxQuoteService() { }

    /** Creates a locked quote from a rate source quote. */
    public static FxQuote createQuote(RateQuote rate, java.time.Duration ttl) {
        String quoteId = "fxq_" + UUID.randomUUID().toString().replace("-", "");
        Instant expiresAt = Instant.now().plus(ttl);
        String tamperCheck = computeTamperCheck(quoteId, rate.fromCurrency(), rate.toCurrency(),
                rate.rate(), rate.source(), expiresAt);
        return new FxQuote(quoteId, rate.fromCurrency(), rate.toCurrency(), rate.rate(),
                rate.source(), expiresAt, tamperCheck);
    }

    /** Verifies a quote has not expired and not been tampered. */
    public static boolean isValid(FxQuote quote, Instant now) {
        if (!now.isBefore(quote.expiresAt())) return false; // expired
        String expected = computeTamperCheck(quote.quoteId(), quote.fromCurrency(), quote.toCurrency(),
                quote.rate(), quote.source(), quote.expiresAt());
        return quote.tamperCheck().equals(expected);
    }

    /** Converts an amount with declared rounding. */
    public static long convertAmount(long amountMinor, BigDecimal rate, RoundingMode mode) {
        BigDecimal converted = BigDecimal.valueOf(amountMinor).multiply(rate);
        return switch (mode) {
            case HALF_UP -> converted.setScale(0, java.math.RoundingMode.HALF_UP).longValue();
            case HALF_EVEN -> converted.setScale(0, java.math.RoundingMode.HALF_EVEN).longValue();
            case DOWN -> converted.setScale(0, java.math.RoundingMode.DOWN).longValue();
        };
    }

    /** Computes a tamper check for a quote. */
    private static String computeTamperCheck(String quoteId, String from, String to, BigDecimal rate,
                                             String source, Instant expiresAt) {
        String canonical = quoteId + "|" + from + "|" + to + "|" + rate + "|" + source + "|" + O_FORMAT.format(expiresAt);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
