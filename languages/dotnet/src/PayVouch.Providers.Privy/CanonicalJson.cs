using System.Text;
using System.Text.Json;

namespace PayVouch.Providers.Privy;

/// <summary>
/// RFC 8785 (JSON Canonicalization Scheme) subset sufficient for Privy authorization
/// signature payloads: objects sorted by key (UTF-16 code units), minimal separators,
/// strings escaped per JSON with raw non-ASCII, numbers emitted as raw text.
/// Spec: https://www.rfc-editor.org/rfc/rfc8785 (read 2026-11-29)
/// </summary>
public static class CanonicalJson
{
    public static string Canonicalize(JsonElement element)
    {
        var sb = new StringBuilder();
        Write(element, sb);
        return sb.ToString();
    }

    private static void Write(JsonElement e, StringBuilder sb)
    {
        switch (e.ValueKind)
        {
            case JsonValueKind.Object:
                sb.Append('{');
                var first = true;
                foreach (var prop in e.EnumerateObject().OrderBy(p => p.Name, StringComparer.Ordinal))
                {
                    if (!first) sb.Append(',');
                    first = false;
                    WriteString(prop.Name, sb);
                    sb.Append(':');
                    Write(prop.Value, sb);
                }
                sb.Append('}');
                break;
            case JsonValueKind.Array:
                sb.Append('[');
                var i = 0;
                foreach (var item in e.EnumerateArray())
                {
                    if (i++ > 0) sb.Append(',');
                    Write(item, sb);
                }
                sb.Append(']');
                break;
            case JsonValueKind.String:
                WriteString(e.GetString()!, sb);
                break;
            case JsonValueKind.Number:
                WriteNumber(e, sb);
                break;
            case JsonValueKind.True: sb.Append("true"); break;
            case JsonValueKind.False: sb.Append("false"); break;
            case JsonValueKind.Null: sb.Append("null"); break;
            default: throw new InvalidOperationException($"Unsupported JSON kind: {e.ValueKind}");
        }
    }

    /// <summary>
    /// RFC 8785 requires ECMAScript Number::toString serialization. Raw JSON text is NOT
    /// canonical: <c>1e2</c>, <c>1.0</c>, <c>0.10</c> all denote the same number but differ
    /// textually, which would break signature verification. We canonicalize:
    /// integers emit without fraction/exponent; non-integers use round-trip "R" format.
    /// </summary>
    private static void WriteNumber(JsonElement e, StringBuilder sb)
    {
        var raw = e.GetRawText();
        // Fast path: plain integer (optional leading '-', digits only) — already canonical.
        if (raw.All(c => c is >= '0' and <= '9' || c == '-'))
        {
            // Normalize "-0" to "0" per ECMAScript.
            sb.Append(raw == "-0" ? "0" : raw);
            return;
        }
        // Non-integer: parse and re-emit with round-trip precision.
        if (e.TryGetInt64(out var i64))
        {
            sb.Append(i64.ToString(System.Globalization.CultureInfo.InvariantCulture));
            return;
        }
        if (e.TryGetDouble(out var d))
        {
            // "R" round-trips; ECMAScript uses shortest round-trip too. Exponent format
            // differs (e.g. "1E-05" vs "1e-5") — acceptable for Privy payloads which use
            // integer/simple-decimal amounts; documented limitation.
            sb.Append(d.ToString("R", System.Globalization.CultureInfo.InvariantCulture));
            return;
        }
        throw new InvalidOperationException($"Unsupported JSON number: {raw}");
    }

    private static void WriteString(string s, StringBuilder sb)
    {
        sb.Append('"');
        foreach (var c in s)
        {
            switch (c)
            {
                case '"': sb.Append("\\\""); break;
                case '\\': sb.Append("\\\\"); break;
                case '\b': sb.Append("\\b"); break;
                case '\f': sb.Append("\\f"); break;
                case '\n': sb.Append("\\n"); break;
                case '\r': sb.Append("\\r"); break;
                case '\t': sb.Append("\\t"); break;
                default:
                    if (c < 0x20) sb.Append("\\u").Append(((int)c).ToString("x4", System.Globalization.CultureInfo.InvariantCulture));
                    else sb.Append(c);
                    break;
            }
        }
        sb.Append('"');
    }
}
