package dev.payvouch.core.iso20022;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** T-P4.1-S3-U/I/S: ISO 20022 and cross-border data (ported from dotnet Iso20022Tests). */
class Iso20022Test {

    private static Iso20022Message sample() {
        return Iso20022Mapper.fromIntent("msg-1", "e2e-1", 10000, "EUR",
                "Alice", "Bob", "DE123", "DE456", "invoice");
    }

    @Test
    void schemaTests() {
        String xml = Iso20022Mapper.toXml(sample());
        assertTrue(xml.contains("MsgId"));
        assertTrue(xml.contains("EndToEndId"));
        assertTrue(xml.contains("InstdAmt"));
    }

    @Test
    void roundTripKeepsData() {
        Iso20022Message msg = sample();
        String xml = Iso20022Mapper.toXml(msg);
        Iso20022Message parsed = Iso20022Mapper.fromXml(xml);
        assertNotNull(parsed);
        assertEquals(msg.messageId(), parsed.messageId());
        assertEquals(msg.endToEndId(), parsed.endToEndId());
        assertEquals(msg.amountMinor(), parsed.amountMinor());
        assertEquals(msg.currency(), parsed.currency());
        assertEquals(msg.debtorName(), parsed.debtorName());
        assertEquals(msg.creditorName(), parsed.creditorName());
        assertEquals(msg.remittanceInfo(), parsed.remittanceInfo());
    }

    @Test
    void validationPerCorridor() {
        Iso20022Message valid = Iso20022Mapper.fromIntent("msg-1", "e2e-1", 10000, "EUR",
                "Alice", "Bob", "DE12345678901234567890", "DE98765432109876543210", null);
        assertNull(Iso20022Validator.validate(valid, "SEPA"));

        Iso20022Message invalid = Iso20022Mapper.fromIntent("msg-1", "e2e-1", 10000, "EUR",
                "Alice", "Bob", "DE123", "US123", null);
        assertNotNull(Iso20022Validator.validate(invalid, "SEPA"));
    }

    @Test
    void produceOneSampleMessageSmoke() {
        Iso20022Message msg = Iso20022Mapper.fromIntent("msg-1", "e2e-1", 10000, "EUR",
                "Alice", "Bob", "DE12345678901234567890", "DE98765432109876543210", "invoice-1");
        String xml = Iso20022Mapper.toXml(msg);
        assertTrue(xml.contains("<Document>"));
        assertTrue(xml.contains("msg-1"));
    }
}
