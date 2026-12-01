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
    /// <summary>
    /// Creates a locked quote from a rate source quote.
    /// </summary>
    /// <param name="rate">The rate quote from the source.</param>
    /// <param name="ttl">Quote time-to-live.</param>
    /// <param name="tamperKey">
    /// Optional HMAC key. When supplied, the tamper check is an HMAC-SHA256 and cannot be
    /// forged without the key. When null, a plain SHA-256 checksum is produced — this is
    /// an integrity check only, NOT tamper-proof; anyone can recompute it.
    /// </param>
    public static FxQuote CreateQuote(RateQuote rate, TimeSpan ttl, byte[]? tamperKey = null)
    {
        var quoteId = "fxq_" + Guid.NewGuid().ToString("N");
        var expiresAt = DateTimeOffset.UtcNow + ttl;
        var tamperCheck = ComputeTamperCheck(quoteId, rate.FromCurrency, rate.ToCurrency, rate.Rate, rate.Source, expiresAt, tamperKey);
        return new FxQuote(quoteId, rate.FromCurrency, rate.ToCurrency, rate.Rate, rate.Source, expiresAt, tamperCheck);
    }

    /// <summary>
    /// Verifies a quote has not expired and not been tampered.
    /// </summary>
    /// <param name="quote">The quote to verify.</param>
    /// <param name="now">The current time.</param>
    /// <param name="tamperKey">The same HMAC key passed to <see cref="CreateQuote"/>. Required for keyed quotes.</param>
    public static bool IsValid(FxQuote quote, DateTimeOffset now, byte[]? tamperKey = null)
    {
        if (now >= quote.ExpiresAt) return false; // expired
        var expected = ComputeTamperCheck(quote.QuoteId, quote.FromCurrency, quote.ToCurrency, quote.Rate, quote.Source, quote.ExpiresAt, tamperKey);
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

    /// <summary>
    /// Computes the tamper check. With a key: HMAC-SHA256 (unforgeable). Without: plain
    /// SHA-256 checksum (forgeable — integrity only). Fields are length-prefixed so no
    /// field content can forge a delimiter collision.
    /// </summary>
    private static string ComputeTamperCheck(string quoteId, string from, string to, decimal rate, string source, DateTimeOffset expiresAt, byte[]? tamperKey)
    {
        var sb = new StringBuilder(128);
        AppendField(sb, quoteId);
        AppendField(sb, from);
        AppendField(sb, to);
        AppendField(sb, rate.ToString(System.Globalization.CultureInfo.InvariantCulture));
        AppendField(sb, source);
        AppendField(sb, expiresAt.UtcDateTime.ToString("O", System.Globalization.CultureInfo.InvariantCulture));
        var canonical = sb.ToString();
        var bytes = Encoding.UTF8.GetBytes(canonical);
        if (tamperKey is not null)
            return Convert.ToHexString(HMACSHA256.HashData(tamperKey, bytes)).ToLowerInvariant();
        return Convert.ToHexString(SHA256.HashData(bytes)).ToLowerInvariant();
    }

    private static void AppendField(StringBuilder sb, string value)
    {
        var bytes = Encoding.UTF8.GetByteCount(value);
        sb.Append(bytes).Append(':').Append(value).Append(';');
    }
}
