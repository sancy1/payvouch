namespace PayVouch.Core;

/// <summary>
/// ISO 4217 minor-unit exponents. Used to compare money thresholds in major units so a
/// limit is not off by orders of magnitude across currencies (e.g. JPY has 0 decimals,
/// KWD has 3). This does NOT normalise for fiat value — 500 USD and 500 JPY are not
/// equivalent in purchasing power; callers needing fiat-equivalent limits must apply
/// their own rates (the library supplies none).
/// </summary>
public static class CurrencyUnits
{
    /// <summary>Returns the ISO 4217 minor-unit exponent for a currency (default 2).</summary>
    public static int Exponent(string? currency)
    {
        if (string.IsNullOrWhiteSpace(currency)) return 2;
        return currency.ToUpperInvariant() switch
        {
            // Zero-decimal currencies
            "BIF" or "CLP" or "DJF" or "GNF" or "ISK" or "JPY" or "KMF" or "KRW" or "PYG" or "RWF" or "UGX" or "UYI" or "VND" or "VUV" or "XAF" or "XOF" or "XPF" => 0,
            // Three-decimal currencies
            "BHD" or "JOD" or "KWD" or "LYD" or "OMR" or "TND" => 3,
            // One-decimal / special
            "MGA" or "MRU" => 1,
            _ => 2,
        };
    }

    /// <summary>Converts a major-unit amount to minor units for the given currency.</summary>
    public static long ToMinorUnits(decimal majorUnits, string? currency)
    {
        var factor = (decimal)Math.Pow(10, Exponent(currency));
        return (long)(majorUnits * factor);
    }

    /// <summary>Converts minor units to major units for the given currency.</summary>
    public static decimal ToMajorUnits(long minorUnits, string? currency)
    {
        var factor = (decimal)Math.Pow(10, Exponent(currency));
        return minorUnits / factor;
    }
}
