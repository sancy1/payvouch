using System.Collections.Frozen;
using System.Text.Json;

namespace PayVouch.Core.Money;

/// <summary>
/// ISO 4217 currency with its minor-unit exponent, loaded from the shared data file
/// specification/data/currencies.json (embedded). Codes with no minor unit are rejected.
/// </summary>
public readonly record struct Currency : IEquatable<Currency>
{
    public string Code { get; }
    public int Exponent { get; }

    private Currency(string code, int exponent)
    {
        Code = code;
        Exponent = exponent;
    }

    private static FrozenDictionary<string, int?>? _table;

    private static FrozenDictionary<string, int?> Table => _table ??= LoadTable();

    private static FrozenDictionary<string, int?> LoadTable()
    {
        var assembly = typeof(Currency).Assembly;
        using var stream = assembly.GetManifestResourceStream("PayVouch.Core.currencies.json")
            ?? throw new InvalidOperationException("currencies.json embedded resource missing");
        using var doc = JsonDocument.Parse(stream);
        var dict = new Dictionary<string, int?>(StringComparer.Ordinal);
        foreach (var prop in doc.RootElement.GetProperty("currencies").EnumerateObject())
            dict[prop.Name] = prop.Value.ValueKind == JsonValueKind.Null ? null : prop.Value.GetInt32();
        return dict.ToFrozenDictionary(StringComparer.Ordinal);
    }

    /// <summary>Creates a currency from an ISO 4217 code. Rejects unknown codes and codes with no minor unit.</summary>
    public static Currency FromCode(string code)
    {
        if (code is null || code.Length != 3 || code.Any(c => c is < 'A' or > 'Z'))
            throw new ArgumentException($"Invalid currency code '{code}': must be three uppercase letters.", nameof(code));
        if (!Table.TryGetValue(code, out var exponent))
            throw new ArgumentException($"Unknown currency code '{code}'.", nameof(code));
        if (exponent is null)
            throw new ArgumentException($"Currency '{code}' has no minor unit and cannot represent money.", nameof(code));
        return new Currency(code, exponent.Value);
    }

    public bool Equals(Currency other) => Code == other.Code;
    public override int GetHashCode() => Code.GetHashCode(StringComparison.Ordinal);
    public override string ToString() => Code;
}
