using PayVouch.Core.Iso20022;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P4.1-S3-U/I/S: ISO 20022 and cross-border data.</summary>
public class Iso20022Tests
{
    [Fact]
    public void Schema_tests()
    {
        var msg = Iso20022Mapper.FromIntent("msg-1", "e2e-1", 10000, "EUR", "Alice", "Bob", "DE123", "DE456", "invoice");
        var xml = Iso20022Mapper.ToXml(msg);
        Assert.Contains("MsgId", xml);
        Assert.Contains("EndToEndId", xml);
        Assert.Contains("InstdAmt", xml);
    }

    [Fact]
    public void Round_trip_keeps_data()
    {
        var msg = Iso20022Mapper.FromIntent("msg-1", "e2e-1", 10000, "EUR", "Alice", "Bob", "DE123", "DE456", "invoice");
        var xml = Iso20022Mapper.ToXml(msg);
        var parsed = Iso20022Mapper.FromXml(xml);
        Assert.NotNull(parsed);
        Assert.Equal(msg.MessageId, parsed!.MessageId);
        Assert.Equal(msg.EndToEndId, parsed.EndToEndId);
        Assert.Equal(msg.AmountMinor, parsed.AmountMinor);
        Assert.Equal(msg.Currency, parsed.Currency);
        Assert.Equal(msg.DebtorName, parsed.DebtorName);
        Assert.Equal(msg.CreditorName, parsed.CreditorName);
        Assert.Equal(msg.RemittanceInfo, parsed.RemittanceInfo);
    }

    [Fact]
    public void Validation_per_corridor()
    {
        var valid = Iso20022Mapper.FromIntent("msg-1", "e2e-1", 10000, "EUR", "Alice", "Bob", "DE12345678901234567890", "DE98765432109876543210");
        Assert.Null(Iso20022Validator.Validate(valid, "SEPA"));

        var invalid = Iso20022Mapper.FromIntent("msg-1", "e2e-1", 10000, "EUR", "Alice", "Bob", "DE123", "US123");
        Assert.NotNull(Iso20022Validator.Validate(invalid, "SEPA"));
    }

    [Fact]
    public void Produce_one_sample_message_smoke()
    {
        var msg = Iso20022Mapper.FromIntent("msg-1", "e2e-1", 10000, "EUR", "Alice", "Bob", "DE12345678901234567890", "DE98765432109876543210", "invoice-1");
        var xml = Iso20022Mapper.ToXml(msg);
        Assert.Contains("<Document>", xml);
        Assert.Contains("msg-1", xml);
    }
}
