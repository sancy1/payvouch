using System.Text;
using System.Text.Json;

namespace PayVouch.Core.Intents;

/// <summary>
/// RFC 8785 (JCS) canonical JSON writer for the JSON subset used by intents:
/// objects, arrays, strings, integers, booleans, null. Non-integer numbers are rejected
/// (canonVersion 1; amounts are strings so no floats appear).
/// </summary>
public static class CanonicalJson
{
    public static string Write(JsonElement element)
    {
        var sb = new StringBuilder();
        WriteValue(sb, element);
        return sb.ToString();
    }

    private static void WriteValue(StringBuilder sb, JsonElement element)
    {
        switch (element.ValueKind)
        {
            case JsonValueKind.Object:
                sb.Append('{');
                var first = true;
                foreach (var prop in element.EnumerateObject().OrderBy(p => p.Name, StringComparer.Ordinal))
                {
                    if (!first) sb.Append(',');
                    first = false;
                    WriteString(sb, prop.Name);
                    sb.Append(':');
                    WriteValue(sb, prop.Value);
                }
                sb.Append('}');
                break;
            case JsonValueKind.Array:
                sb.Append('[');
                var firstItem = true;
                foreach (var item in element.EnumerateArray())
                {
                    if (!firstItem) sb.Append(',');
                    firstItem = false;
                    WriteValue(sb, item);
                }
                sb.Append(']');
                break;
            case JsonValueKind.String:
                WriteString(sb, element.GetString()!);
                break;
            case JsonValueKind.Number:
                if (element.TryGetInt64(out var integer))
                    sb.Append(integer.ToString(System.Globalization.CultureInfo.InvariantCulture));
                else
                    throw new InvalidOperationException("Non-integer numbers are not supported by canonVersion 1.");
                break;
            case JsonValueKind.True: sb.Append("true"); break;
            case JsonValueKind.False: sb.Append("false"); break;
            case JsonValueKind.Null: sb.Append("null"); break;
            default: throw new InvalidOperationException($"Unsupported JSON kind {element.ValueKind}.");
        }
    }

    /// <summary>JCS string escaping: minimal escapes, U+2028/U+2029 escaped, non-ASCII as UTF-8.</summary>
    public static void WriteString(StringBuilder sb, string value)
    {
        sb.Append('"');
        foreach (var c in value)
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
                case '\u2028': sb.Append("\\u2028"); break;
                case '\u2029': sb.Append("\\u2029"); break;
                default:
                    if (c < 0x20) sb.Append("\\u").Append(((int)c).ToString("x4", System.Globalization.CultureInfo.InvariantCulture));
                    else sb.Append(c);
                    break;
            }
        }
        sb.Append('"');
    }
}
