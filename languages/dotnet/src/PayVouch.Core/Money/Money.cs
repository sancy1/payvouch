using System.Globalization;
using System.Numerics;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Text.RegularExpressions;

namespace PayVouch.Core.Money;

/// <summary>
/// Exact money: signed 64-bit integer minor units plus an ISO 4217 currency.
/// Never floating point. Arithmetic is checked; allocation uses largest remainder.
/// </summary>
[JsonConverter(typeof(MoneyJsonConverter))]
public readonly partial record struct Money : IEquatable<Money>, IComparable<Money>
{
    public long MinorUnits { get; }
    public Currency Currency { get; }

    public Money(long minorUnits, Currency currency)
    {
        MinorUnits = minorUnits;
        Currency = currency;
    }

    public static Money Of(long minorUnits, string currencyCode) => new(minorUnits, Currency.FromCode(currencyCode));

    public Money Add(Money other)
    {
        EnsureSameCurrency(other);
        return new Money(checked(MinorUnits + other.MinorUnits), Currency);
    }

    public Money Subtract(Money other)
    {
        EnsureSameCurrency(other);
        return new Money(checked(MinorUnits - other.MinorUnits), Currency);
    }

    public Money Multiply(int factor) => new(checked(MinorUnits * factor), Currency);

    public int CompareTo(Money other)
    {
        EnsureSameCurrency(other);
        return MinorUnits.CompareTo(other.MinorUnits);
    }

    public static bool operator <(Money a, Money b) => a.CompareTo(b) < 0;
    public static bool operator <=(Money a, Money b) => a.CompareTo(b) <= 0;
    public static bool operator >(Money a, Money b) => a.CompareTo(b) > 0;
    public static bool operator >=(Money a, Money b) => a.CompareTo(b) >= 0;

    public bool Equals(Money other) => MinorUnits == other.MinorUnits && Currency == other.Currency;
    public override int GetHashCode() => HashCode.Combine(MinorUnits, Currency);
    public override string ToString() => $"{Currency.Code} {FormatMajor()}";

    /// <summary>Major units with the currency's exponent decimals (presentation only; stored form is minor units).</summary>
    public string FormatMajor()
    {
        var exp = Currency.Exponent;
        var negative = MinorUnits < 0;
        var abs = negative ? -(BigInteger)MinorUnits : MinorUnits;
        var major = abs / BigInteger.Pow(10, exp);
        var frac = abs % BigInteger.Pow(10, exp);
        var fracStr = frac.ToString(CultureInfo.InvariantCulture).PadLeft(exp, '0');
        return (negative ? "-" : "") + major.ToString(CultureInfo.InvariantCulture)
            + (exp > 0 ? "." + fracStr : "");
    }

    /// <summary>
    /// Largest-remainder allocation: splits a non-negative amount into parts proportional to
    /// positive integer weights. Parts always sum exactly to the amount; ties go to the earliest part.
    /// </summary>
    public static IReadOnlyList<Money> Allocate(Money amount, IReadOnlyList<long> weights)
    {
        if (amount.MinorUnits < 0) throw new ArgumentException("Allocation requires a non-negative amount.", nameof(amount));
        if (weights.Count == 0) throw new ArgumentException("At least one weight is required.", nameof(weights));
        if (weights.Any(w => w <= 0)) throw new ArgumentException("Weights must be positive.", nameof(weights));

        var totalWeight = weights.Aggregate(BigInteger.Zero, (sum, w) => sum + w);
        var amountBig = (BigInteger)amount.MinorUnits;
        var floors = new long[weights.Count];
        var remainders = new BigInteger[weights.Count];
        var assigned = BigInteger.Zero;

        for (var i = 0; i < weights.Count; i++)
        {
            var numerator = amountBig * weights[i];
            var quotient = BigInteger.DivRem(numerator, totalWeight, out var remainder);
            floors[i] = (long)quotient;
            remainders[i] = remainder;
            assigned += quotient;
        }

        var leftover = (int)(amountBig - assigned);
        var order = Enumerable.Range(0, weights.Count)
            .OrderByDescending(i => remainders[i])
            .ThenBy(i => i) // ties to the earliest part
            .Take(leftover);
        foreach (var i in order) floors[i] = checked(floors[i] + 1);

        return floors.Select(f => new Money(f, amount.Currency)).ToList();
    }

    private void EnsureSameCurrency(Money other)
    {
        if (Currency != other.Currency)
            throw new InvalidOperationException($"Currency mismatch: {Currency.Code} vs {other.Currency.Code}.");
    }

    private sealed partial class MoneyJsonConverter : JsonConverter<Money>
    {
        [GeneratedRegex(@"^-?\d+$")]
        private static partial Regex IntegerPattern();

        public override Money Read(ref Utf8JsonReader reader, Type typeToConvert, JsonSerializerOptions options)
        {
            if (reader.TokenType != JsonTokenType.StartObject) throw new JsonException("Money must be an object.");
            string? amountMinor = null;
            string? currency = null;
            while (reader.Read())
            {
                if (reader.TokenType == JsonTokenType.EndObject) break;
                if (reader.TokenType != JsonTokenType.PropertyName) throw new JsonException("Expected property name.");
                var name = reader.GetString();
                reader.Read();
                switch (name)
                {
                    case "amountMinor":
                        if (reader.TokenType != JsonTokenType.String) throw new JsonException("amountMinor must be a string.");
                        amountMinor = reader.GetString();
                        break;
                    case "currency":
                        if (reader.TokenType != JsonTokenType.String) throw new JsonException("currency must be a string.");
                        currency = reader.GetString();
                        break;
                    default:
                        throw new JsonException($"Unknown Money property '{name}'.");
                }
            }
            if (amountMinor is null || currency is null) throw new JsonException("Money requires amountMinor and currency.");
            if (!IntegerPattern().IsMatch(amountMinor)) throw new JsonException($"Invalid amountMinor '{amountMinor}'.");
            if (!long.TryParse(amountMinor, NumberStyles.Integer, CultureInfo.InvariantCulture, out var minor))
                throw new JsonException($"amountMinor '{amountMinor}' exceeds int64.");
            return new Money(minor, Currency.FromCode(currency));
        }

        public override void Write(Utf8JsonWriter writer, Money value, JsonSerializerOptions options)
        {
            writer.WriteStartObject();
            writer.WriteString("amountMinor", value.MinorUnits.ToString(CultureInfo.InvariantCulture));
            writer.WriteString("currency", value.Currency.Code);
            writer.WriteEndObject();
        }
    }
}
