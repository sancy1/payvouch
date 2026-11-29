using System.Security.Cryptography;
using System.Text;

namespace PayVouch.Core.Fx;

/// <summary>Rate source interface. The library supplies no rates.</summary>
public interface IRateSource
{
    Task<RateQuote> GetRateAsync(string fromCurrency, string toCurrency, CancellationToken cancellationToken = default);
}

/// <summary>A rate quote from a source.</summary>
public sealed record RateQuote(string FromCurrency, string ToCurrency, decimal Rate, string Source, DateTimeOffset At);

/// <summary>A locked FX quote with expiry and tamper check.</summary>
public sealed record FxQuote(
    string QuoteId,
    string FromCurrency,
    string ToCurrency,
    decimal Rate,
    string Source,
    DateTimeOffset ExpiresAt,
    string TamperCheck);

/// <summary>Declared rounding policy.</summary>
public enum RoundingMode { HalfUp, HalfEven, Down }

/// <summary>
/// FX, fees and quotes (PV-17). Locks a quoted rate, source and expiry to the intent
/// and records fees and conversion rounding explicitly. The library supplies no rates.
/// </summary>
public static class FxQuoteService
{
    /// <summary>Creates a locked quote from a rate source quote.</summary>
    public static FxQuote CreateQuote(RateQuote rate, TimeSpan ttl)
    {
        var quoteId = "fxq_" + Guid.NewGuid().ToString("N");
        var expiresAt = DateTimeOffset.UtcNow + ttl;
        var tamperCheck = ComputeTamperCheck(quoteId, rate.FromCurrency, rate.ToCurrency, rate.Rate, rate.Source, expiresAt);
        return new FxQuote(quoteId, rate.FromCurrency, rate.ToCurrency, rate.Rate, rate.Source, expiresAt, tamperCheck);
    }

    /// <summary>Verifies a quote has not expired and not been tampered.</summary>
    public static bool IsValid(FxQuote quote, DateTimeOffset now)
    {
        if (now >= quote.ExpiresAt) return false; // expired
        var expected = ComputeTamperCheck(quote.QuoteId, quote.FromCurrency, quote.ToCurrency, quote.Rate, quote.Source, quote.ExpiresAt);
        return string.Equals(quote.TamperCheck, expected, StringComparison.Ordinal);
    }

    /// <summary>Converts an amount with declared rounding.</summary>
    public static long ConvertAmount(long amountMinor, decimal rate, RoundingMode mode)
    {
        var converted = amountMinor * rate;
        return mode switch
        {
            RoundingMode.HalfUp => (long)Math.Round(converted, MidpointRounding.AwayFromZero),
            RoundingMode.HalfEven => (long)Math.Round(converted, MidpointRounding.ToEven),
            RoundingMode.Down => (long)Math.Floor(converted),
            _ => (long)Math.Round(converted, MidpointRounding.AwayFromZero),
        };
    }

    /// <summary>Computes a tamper check for a quote.</summary>
    private static string ComputeTamperCheck(string quoteId, string from, string to, decimal rate, string source, DateTimeOffset expiresAt)
    {
        var canonical = $"{quoteId}|{from}|{to}|{rate}|{source}|{expiresAt:O}";
        return Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(canonical))).ToLowerInvariant();
    }
}
