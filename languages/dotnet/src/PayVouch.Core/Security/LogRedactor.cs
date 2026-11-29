using System.Text.RegularExpressions;

namespace PayVouch.Core.Security;

/// <summary>
/// Scans log text for card numbers (Luhn-valid), key prefixes and secret assignments and redacts them.
/// Use before writing any log line that may contain provider responses or user input.
/// </summary>
public static partial class LogRedactor
{
    private static readonly string[] KeyPrefixes =
    [
        "sk_live_", "sk_test_", "pk_live_", "pk_test_",
        "FLWSECK_TEST-", "FLWSECK_LIVE-", "FLWPUBK_TEST-", "FLWPUBK_LIVE-",
    ];

    [GeneratedRegex(@"\b\d(?:[ -]?\d){12,18}\b")]
    private static partial Regex CardCandidate();

    [GeneratedRegex(@"(?i)(api[_-]?key|secret|token|password)\s*[:=]\s*[""'][^""']{8,}[""']")]
    private static partial Regex SecretAssignment();

    public static string Redact(string? message)
    {
        if (string.IsNullOrEmpty(message)) return string.Empty;
        var result = message;
        foreach (var prefix in KeyPrefixes)
            result = Regex.Replace(result, Regex.Escape(prefix) + @"[A-Za-z0-9_\-]*", "[REDACTED]");
        result = SecretAssignment().Replace(result, m =>
        {
            var idx = m.Value.IndexOfAny([':', '=']);
            return m.Value[..(idx + 1)] + " [REDACTED]";
        });
        result = CardCandidate().Replace(result, m => LuhnValid(m.Value) ? "[REDACTED]" : m.Value);
        return result;
    }

    private static bool LuhnValid(string digits)
    {
        var clean = digits.Where(char.IsDigit).ToArray();
        if (clean.Length is < 13 or > 19) return false;
        var sum = 0;
        var doubleDigit = false;
        for (var i = clean.Length - 1; i >= 0; i--)
        {
            var d = clean[i] - '0';
            if (doubleDigit)
            {
                d *= 2;
                if (d > 9) d -= 9;
            }
            sum += d;
            doubleDigit = !doubleDigit;
        }
        return sum % 10 == 0;
    }
}
