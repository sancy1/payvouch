using System.Security.Cryptography;
using System.Text;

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
        // PostgreSQL timestamptz has microsecond precision; truncate so the hash survives a DB round-trip.
        occurredAt = TruncateToMicroseconds(occurredAt);
        recordedAt = TruncateToMicroseconds(recordedAt);
        var draft = new EvidenceEntry(seq, tenantId, eventType, schemaVersion, occurredAt, recordedAt,
            redactedPayload, prevHash, string.Empty);
        var hash = ComputeHash(prevHash, draft.CanonicalWithoutHash());
        return draft with { EntryHash = hash };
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
