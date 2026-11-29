using System.Xml.Linq;

namespace PayVouch.Core.Iso20022;

/// <summary>ISO 20022 payment intent message (PV-25).</summary>
public sealed record Iso20022Message(
    string MessageId,
    string EndToEndId,
    long AmountMinor,
    string Currency,
    string DebtorName,
    string CreditorName,
    string DebtorAccount,
    string CreditorAccount,
    string? RemittanceInfo = null);

/// <summary>
/// ISO 20022 and cross-border data (PV-25). Maps the payment intent to and from
/// ISO 20022 messages and checks the data each corridor needs. Connectivity is
/// through the user's bank or provider. External entities disabled.
/// </summary>
public static class Iso20022Mapper
{
    /// <summary>Maps a payment intent to an ISO 20022 message.</summary>
    public static Iso20022Message FromIntent(string messageId, string endToEndId, long amountMinor, string currency,
        string debtorName, string creditorName, string debtorAccount, string creditorAccount, string? remittanceInfo = null)
    {
        return new Iso20022Message(messageId, endToEndId, amountMinor, currency, debtorName, creditorName, debtorAccount, creditorAccount, remittanceInfo);
    }

    /// <summary>Serializes to XML (no external entities).</summary>
    public static string ToXml(Iso20022Message message)
    {
        var doc = new XDocument(
            new XElement("Document",
                new XElement("FIToFICstmrCdtTrf",
                    new XElement("GrpHdr",
                        new XElement("MsgId", message.MessageId),
                        new XElement("CreDtTm", DateTimeOffset.UtcNow.ToString("O"))),
                    new XElement("CdtTrfTxInf",
                        new XElement("PmtId",
                            new XElement("EndToEndId", message.EndToEndId)),
                        new XElement("Amt",
                            new XElement("InstdAmt", new XAttribute("Ccy", message.Currency), message.AmountMinor)),
                        new XElement("Dbtr", new XElement("Nm", message.DebtorName)),
                        new XElement("DbtrAcct", new XElement("Id", new XElement("Othr", new XElement("Id", message.DebtorAccount)))),
                        new XElement("Cdtr", new XElement("Nm", message.CreditorName)),
                        new XElement("CdtrAcct", new XElement("Id", new XElement("Othr", new XElement("Id", message.CreditorAccount)))),
                        message.RemittanceInfo is not null ? new XElement("RmtInf", new XElement("Ustrd", message.RemittanceInfo)) : null))));
        return doc.ToString(SaveOptions.DisableFormatting);
    }

    /// <summary>Parses from XML (external entities disabled by default in .NET).</summary>
    public static Iso20022Message? FromXml(string xml)
    {
        try
        {
            var doc = XDocument.Parse(xml, LoadOptions.None);
            var msgId = doc.Descendants("MsgId").FirstOrDefault()?.Value;
            var e2e = doc.Descendants("EndToEndId").FirstOrDefault()?.Value;
            var amt = doc.Descendants("InstdAmt").FirstOrDefault();
            var amount = long.TryParse(amt?.Value, out var a) ? a : 0;
            var ccy = amt?.Attribute("Ccy")?.Value ?? "";
            var debtor = doc.Descendants("Dbtr").Descendants("Nm").FirstOrDefault()?.Value ?? "";
            var creditor = doc.Descendants("Cdtr").Descendants("Nm").FirstOrDefault()?.Value ?? "";
            var debtorAcct = doc.Descendants("DbtrAcct").Descendants("Id").FirstOrDefault()?.Value ?? "";
            var creditorAcct = doc.Descendants("CdtrAcct").Descendants("Id").FirstOrDefault()?.Value ?? "";
            var remittance = doc.Descendants("Ustrd").FirstOrDefault()?.Value;
            if (msgId is null || e2e is null) return null;
            return new Iso20022Message(msgId, e2e, amount, ccy, debtor, creditor, debtorAcct, creditorAcct, remittance);
        }
        catch { return null; }
    }
}

/// <summary>ISO 20022 validator: checks required fields per corridor.</summary>
public static class Iso20022Validator
{
    /// <summary>Validates a message for a corridor. Returns error or null.</summary>
    public static string? Validate(Iso20022Message message, string corridor)
    {
        if (string.IsNullOrEmpty(message.MessageId)) return "message id required";
        if (string.IsNullOrEmpty(message.EndToEndId)) return "end-to-end id required";
        if (message.AmountMinor <= 0) return "amount must be positive";
        if (string.IsNullOrEmpty(message.Currency)) return "currency required";
        if (string.IsNullOrEmpty(message.DebtorName)) return "debtor name required";
        if (string.IsNullOrEmpty(message.CreditorName)) return "creditor name required";
        if (string.IsNullOrEmpty(message.DebtorAccount)) return "debtor account required";
        if (string.IsNullOrEmpty(message.CreditorAccount)) return "creditor account required";
        // Corridor-specific: SEPA requires IBAN.
        if (corridor == "SEPA" && !message.CreditorAccount.StartsWith("DE", StringComparison.Ordinal) && message.CreditorAccount.Length < 15)
            return "SEPA requires valid IBAN";
        return null;
    }
}
