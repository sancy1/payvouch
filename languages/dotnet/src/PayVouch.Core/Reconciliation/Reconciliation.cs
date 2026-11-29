using System.Globalization;
using System.Xml.Linq;

namespace PayVouch.Core.Reconciliation;

/// <summary>A settlement record from a provider or bank statement.</summary>
public sealed record SettlementRecord(
    string Reference,
    long AmountMinor,
    string Currency,
    DateOnly Date,
    string Source);

/// <summary>A classified reconciliation break with owner and age.</summary>
public sealed record ReconBreak(
    string Classification,
    string Owner,
    int AgeDays,
    string? Reference,
    long? AmountMinor,
    string? Currency,
    string Evidence);

/// <summary>
/// camt.053 importer (ISO 20022). Treats files as hostile input: size limits,
/// strict parsing, no external entities.
/// </summary>
public static class Camt053Importer
{
    public const int MaxFileSizeBytes = 10 * 1024 * 1024; // 10 MB
    public const int MaxEntries = 100_000;

    public static IReadOnlyList<SettlementRecord> Import(string xml, string source = "camt053")
    {
        if (string.IsNullOrWhiteSpace(xml)) throw new ArgumentException("empty file", nameof(xml));
        if (System.Text.Encoding.UTF8.GetByteCount(xml) > MaxFileSizeBytes)
            throw new InvalidOperationException("file exceeds size limit");

        XDocument doc;
        try
        {
            doc = XDocument.Parse(xml, LoadOptions.None);
        }
        catch (System.Xml.XmlException ex)
        {
            throw new InvalidOperationException("invalid XML", ex);
        }

        var records = new List<SettlementRecord>();
        // camt.053: Ntry elements under BkToCstmrStmt/Stmt/Ntry
        foreach (var ntry in doc.Descendants().Where(e => e.Name.LocalName == "Ntry"))
        {
            if (records.Count >= MaxEntries) throw new InvalidOperationException("too many entries");
            var record = ParseNtry(ntry, source);
            if (record is not null) records.Add(record);
        }
        return records;
    }

    private static SettlementRecord? ParseNtry(XElement ntry, string source)
    {
        // Amount: Amt > CcyAmt or Amt (with Ccy attribute)
        var amtEl = ntry.Descendants().FirstOrDefault(e => e.Name.LocalName == "Amt");
        if (amtEl is null) return null;
        var currency = amtEl.Attribute("Ccy")?.Value
            ?? amtEl.Descendants().FirstOrDefault(e => e.Name.LocalName == "Ccy")?.Value
            ?? string.Empty;
        if (!decimal.TryParse(amtEl.Value, NumberStyles.Number, CultureInfo.InvariantCulture, out var amount))
            return null;
        var amountMinor = (long)(amount * 100m); // minor units, 2 decimals

        // Date: BookgDt or ValDt
        var dateEl = ntry.Descendants().FirstOrDefault(e => e.Name.LocalName == "BookgDt")
            ?? ntry.Descendants().FirstOrDefault(e => e.Name.LocalName == "ValDt");
        var dateText = dateEl?.Descendants().FirstOrDefault(e => e.Name.LocalName == "Dt")?.Value
            ?? dateEl?.Value ?? string.Empty;
        if (!DateOnly.TryParse(dateText, CultureInfo.InvariantCulture, DateTimeStyles.None, out var date))
            return null;

        // Reference: Ustrd or EndToEndId or TxId
        var reference = ntry.Descendants().FirstOrDefault(e => e.Name.LocalName == "Ustrd")?.Value
            ?? ntry.Descendants().FirstOrDefault(e => e.Name.LocalName == "EndToEndId")?.Value
            ?? ntry.Descendants().FirstOrDefault(e => e.Name.LocalName == "TxId")?.Value
            ?? string.Empty;

        return new SettlementRecord(reference, amountMinor, currency, date, source);
    }
}

/// <summary>
/// Reconciliation matcher. Matches settlement records to internal operations by
/// reference, then amount + currency + date with declared tolerance.
/// </summary>
public static class ReconciliationMatcher
{
    public sealed record InternalRecord(string Reference, long AmountMinor, string Currency, DateOnly Date);

    public const int DateToleranceDays = 3;

    public static IReadOnlyList<ReconBreak> Match(
        IReadOnlyList<SettlementRecord> external,
        IReadOnlyList<InternalRecord> internalRecords)
    {
        var breaks = new List<ReconBreak>();
        var matchedInternal = new HashSet<int>();

        // Pass 1: match by reference.
        foreach (var ext in external)
        {
            var idx = FindByReference(internalRecords, ext.Reference, matchedInternal);
            if (idx >= 0)
            {
                matchedInternal.Add(idx);
                var internalRec = internalRecords[idx];
                if (internalRec.AmountMinor != ext.AmountMinor || internalRec.Currency != ext.Currency)
                    breaks.Add(new ReconBreak("AMOUNT_MISMATCH", "finance", 0, ext.Reference, ext.AmountMinor, ext.Currency,
                        $"internal={internalRec.AmountMinor} {internalRec.Currency}"));
            }
            else
            {
                // Pass 2: match by amount + currency + date tolerance.
                var idx2 = FindByAmountDate(internalRecords, ext, matchedInternal);
                if (idx2 >= 0)
                {
                    matchedInternal.Add(idx2);
                    var internalRec = internalRecords[idx2];
                    if (internalRec.AmountMinor != ext.AmountMinor)
                        breaks.Add(new ReconBreak("AMOUNT_MISMATCH", "finance", 0, ext.Reference, ext.AmountMinor, ext.Currency,
                            $"internal={internalRec.AmountMinor} {internalRec.Currency}"));
                }
                else
                {
                    breaks.Add(new ReconBreak("MISSING_INTERNAL", "finance", 0, ext.Reference, ext.AmountMinor, ext.Currency,
                        "external record has no internal match"));
                }
            }
        }

        // Internal records with no external match.
        for (var i = 0; i < internalRecords.Count; i++)
        {
            if (!matchedInternal.Contains(i))
            {
                var rec = internalRecords[i];
                breaks.Add(new ReconBreak("MISSING_EXTERNAL", "finance", 0, rec.Reference, rec.AmountMinor, rec.Currency,
                    "internal record has no external match"));
            }
        }

        return breaks;
    }

    private static int FindByReference(IReadOnlyList<InternalRecord> records, string reference, HashSet<int> matched)
    {
        for (var i = 0; i < records.Count; i++)
        {
            if (matched.Contains(i)) continue;
            if (string.Equals(records[i].Reference, reference, StringComparison.OrdinalIgnoreCase)) return i;
        }
        return -1;
    }

    private static int FindByAmountDate(IReadOnlyList<InternalRecord> records, SettlementRecord ext, HashSet<int> matched)
    {
        for (var i = 0; i < records.Count; i++)
        {
            if (matched.Contains(i)) continue;
            var rec = records[i];
            if (rec.AmountMinor == ext.AmountMinor && rec.Currency == ext.Currency
                && Math.Abs(rec.Date.DayNumber - ext.Date.DayNumber) <= DateToleranceDays)
                return i;
        }
        return -1;
    }
}
