using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;

namespace PayVouch.Core.Operations;

/// <summary>
/// Human-readable, provider-safe public reference: pv- + 32 lowercase hex chars (128 bits).
/// NOT a security token; tenant checks always apply (INV-14).
/// </summary>
public sealed partial class PublicRef
{
    public string Value { get; }

    private PublicRef(string value) => Value = value;

    [GeneratedRegex(@"^pv-[0-9a-f]{32}$")]
    private static partial Regex Pattern();

    public static PublicRef Parse(string value)
    {
        if (value is null || !Pattern().IsMatch(value))
            throw new ArgumentException($"Invalid public reference '{value}': expected pv- + 32 lowercase hex chars.", nameof(value));
        return new PublicRef(value);
    }

    /// <summary>Generates a new random public reference (128 bits from a CSPRNG).</summary>
    public static PublicRef New()
    {
        var bytes = RandomNumberGenerator.GetBytes(16);
        return new PublicRef("pv-" + Convert.ToHexString(bytes).ToLowerInvariant());
    }

    public override string ToString() => Value;
    public override bool Equals(object? obj) => obj is PublicRef other && Value == other.Value;
    public override int GetHashCode() => Value.GetHashCode(StringComparison.Ordinal);
    public static bool operator ==(PublicRef? a, PublicRef? b) => a is null ? b is null : a.Equals(b);
    public static bool operator !=(PublicRef? a, PublicRef? b) => !(a == b);
}
