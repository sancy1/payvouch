using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace PayVouch.Core.Evidence;

/// <summary>
/// One hash-linked evidence entry (specification/evidence.md). Append-only.
/// entry_hash = SHA-256( UTF8(prev_hash) || UTF8(canonical_json(entry_without_hash)) ).
/// </summary>
public sealed record EvidenceEntry(
    long Seq,
    Guid TenantId,
    string EventType,
    int SchemaVersion,
    DateTimeOffset OccurredAt,
    DateTimeOffset RecordedAt,
    string RedactedPayload,
    string PrevHash,
    string EntryHash)
{
    public const string GenesisHash = "0000000000000000000000000000000000000000000000000000000000000000";

    /// <summary>Canonical JSON of the entry without entry_hash. Fixed field order, no whitespace.</summary>
    public string CanonicalWithoutHash()
    {
        var sb = new StringBuilder(256);
        sb.Append("{\"seq\":").Append(Seq)
          .Append(",\"tenant_id\":\"").Append(TenantId.ToString("D")).Append('\"')
          .Append(",\"event_type\":").Append(JsonString(EventType))
          .Append(",\"schema_version\":").Append(SchemaVersion)
          .Append(",\"occurred_at\":").Append(JsonString(OccurredAt.ToUniversalTime().ToString("O")))
          .Append(",\"recorded_at\":").Append(JsonString(RecordedAt.ToUniversalTime().ToString("O")))
          .Append(",\"redacted_payload\":").Append(RedactedPayload)
          .Append(",\"prev_hash\":\"").Append(PrevHash).Append('\"')
          .Append('}');
        return sb.ToString();
    }

    public static string ComputeHash(string prevHash, string canonicalWithoutHash)
    {
        var bytes = Encoding.UTF8.GetBytes(prevHash + canonicalWithoutHash);
        return Convert.ToHexStringLower(SHA256.HashData(bytes));
    }

    public static EvidenceEntry Create(
        long seq, Guid tenantId, string eventType, int schemaVersion,
        DateTimeOffset occurredAt, DateTimeOffset recordedAt,
        string redactedPayload, string prevHash)
    {
        // The payload is embedded raw into the canonical form; it must be a single
        // well-formed JSON value or a crafted payload could inject fields (e.g.
        // break out of the object and forge prev_hash). Reject anything else.
        if (!IsWellFormedJson(redactedPayload))
            throw new ArgumentException("redactedPayload must be a single well-formed JSON value", nameof(redactedPayload));
        if (prevHash != GenesisHash && !IsLowerHex(prevHash, 64))
            throw new ArgumentException("prevHash must be 64 lowercase hex chars or the genesis hash", nameof(prevHash));
        // PostgreSQL timestamptz has microsecond precision; truncate so the hash survives a DB round-trip.
        occurredAt = TruncateToMicroseconds(occurredAt);
        recordedAt = TruncateToMicroseconds(recordedAt);
        var draft = new EvidenceEntry(seq, tenantId, eventType, schemaVersion, occurredAt, recordedAt,
            redactedPayload, prevHash, string.Empty);
        var hash = ComputeHash(prevHash, draft.CanonicalWithoutHash());
        return draft with { EntryHash = hash };
    }

    private static bool IsWellFormedJson(string payload)
    {
        if (string.IsNullOrEmpty(payload)) return false;
        try
        {
            using var doc = JsonDocument.Parse(payload);
            return true;
        }
        catch (JsonException)
        {
            return false;
        }
    }

    private static bool IsLowerHex(string value, int length)
    {
        if (value.Length != length) return false;
        foreach (var c in value)
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
        return true;
    }

    private static DateTimeOffset TruncateToMicroseconds(DateTimeOffset value)
    {
        var ticks = value.UtcTicks - (value.UtcTicks % 10); // 10 ticks = 1 microsecond
        return new DateTimeOffset(ticks, TimeSpan.Zero);
    }

    private static string JsonString(string value)
    {
        var sb = new StringBuilder(value.Length + 2);
        sb.Append('"');
        foreach (var c in value)
        {
            switch (c)
            {
                case '"': sb.Append("\\\""); break;
                case '\\': sb.Append("\\\\"); break;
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
        return sb.ToString();
    }
}
