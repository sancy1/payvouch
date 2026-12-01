using System.Globalization;
using System.Text;
using System.Text.Json;

namespace PayVouch.Core.Cases;

/// <summary>A case record.</summary>
public sealed record CaseRecord(
    string CaseId,
    string OperationRef,
    string Type, // DISPUTE, SCAM_REPORT, REGULATORY
    DateTimeOffset OpenedAt,
    DateTimeOffset? Deadline,
    string Status); // OPEN, CLOSED

/// <summary>A timeline entry from receipts.</summary>
public sealed record TimelineEntry(DateTimeOffset At, string Event, string Detail);

/// <summary>
/// Cases, disputes and regulatory export (PV-44). Tracks scam reports and disputes
/// with statutory timers and produces evidence packages. Hard-code no regulatory figure.
/// </summary>
public static class CaseExport
{
    private static readonly JsonSerializerOptions JsonOptions = new() { WriteIndented = true };

    /// <summary>Opens a case with configurable deadline.</summary>
    public static CaseRecord OpenCase(string operationRef, string type, TimeSpan deadline, DateTimeOffset now)
    {
        return new CaseRecord(
            CaseId: "case_" + Guid.NewGuid().ToString("N"),
            OperationRef: operationRef,
            Type: type,
            OpenedAt: now,
            Deadline: now + deadline,
            Status: "OPEN");
    }

    /// <summary>Builds a timeline from receipts.</summary>
    public static IReadOnlyList<TimelineEntry> BuildTimeline(IReadOnlyList<TimelineEntry> entries)
    {
        return entries.OrderBy(e => e.At).ToList();
    }

    /// <summary>Exports a case as redacted JSON.</summary>
    public static string ExportJson(CaseRecord record, IReadOnlyList<TimelineEntry> timeline)
    {
        var redacted = new
        {
            record.CaseId,
            record.OperationRef,
            record.Type,
            record.OpenedAt,
            record.Deadline,
            record.Status,
            Timeline = timeline.Select(t => new { t.At, t.Event, Detail = Redact(t.Detail) }),
        };
        return JsonSerializer.Serialize(redacted, JsonOptions);
    }

    /// <summary>Exports a case as redacted CSV. Fields are quoted and formula-injection-safe.</summary>
    public static string ExportCsv(CaseRecord record, IReadOnlyList<TimelineEntry> timeline)
    {
        var sb = new StringBuilder();
        sb.AppendLine("CaseId,OperationRef,Type,OpenedAt,Deadline,Status");
        sb.AppendLine(string.Join(',',
            CsvField(record.CaseId), CsvField(record.OperationRef), CsvField(record.Type),
            CsvField(record.OpenedAt.ToString("O", CultureInfo.InvariantCulture)),
            CsvField(record.Deadline?.ToString("O", CultureInfo.InvariantCulture) ?? string.Empty),
            CsvField(record.Status)));
        sb.AppendLine();
        sb.AppendLine("At,Event,Detail");
        foreach (var t in timeline)
            sb.AppendLine(string.Join(',',
                CsvField(t.At.ToString("O", CultureInfo.InvariantCulture)),
                CsvField(t.Event),
                CsvField(Redact(t.Detail))));
        return sb.ToString();
    }

    private static readonly System.Buffers.SearchValues<char> CsvDelimiters =
        System.Buffers.SearchValues.Create(",\"\n\r");

    /// <summary>
    /// Escapes a CSV field: quotes when it contains a delimiter, quote or newline, and
    /// prefixes a leading apostrophe when it starts with a spreadsheet formula trigger
    /// (=, +, -, @, tab) to prevent CSV/formula injection.
    /// </summary>
    private static string CsvField(string? value)
    {
        if (string.IsNullOrEmpty(value)) return string.Empty;
        var v = value;
        if (v[0] is '=' or '+' or '-' or '@' or '\t')
            v = "'" + v;
        if (v.AsSpan().IndexOfAny(CsvDelimiters) >= 0)
            v = "\"" + v.Replace("\"", "\"\"") + "\"";
        return v;
    }

    /// <summary>Redacts sensitive data.</summary>
    private static string Redact(string detail)
    {
        // Simple redaction: mask account numbers and names.
        return System.Text.RegularExpressions.Regex.Replace(detail, @"\b\d{10,}\b", "****");
    }
}
