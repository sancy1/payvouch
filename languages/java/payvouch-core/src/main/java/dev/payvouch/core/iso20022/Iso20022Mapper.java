package dev.payvouch.core.iso20022;

import java.io.StringReader;
import java.io.StringWriter;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;

/**
 * ISO 20022 and cross-border data (PV-25). Maps the payment intent to and from
 * ISO 20022 messages and checks the data each corridor needs. Connectivity is
 * through the user's bank or provider. External entities disabled.
 */
public final class Iso20022Mapper {
    private static final DateTimeFormatter O_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSSxxx").withZone(ZoneOffset.UTC);

    private Iso20022Mapper() { }

    /** Maps a payment intent to an ISO 20022 message. */
    public static Iso20022Message fromIntent(String messageId, String endToEndId, long amountMinor,
                                             String currency, String debtorName, String creditorName,
                                             String debtorAccount, String creditorAccount,
                                             String remittanceInfo) {
        return new Iso20022Message(messageId, endToEndId, amountMinor, currency, debtorName,
                creditorName, debtorAccount, creditorAccount, remittanceInfo);
    }

    /** Serializes to XML (no external entities). */
    public static String toXml(Iso20022Message message) {
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
            dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            dbf.setXIncludeAware(false);
            dbf.setExpandEntityReferences(false);
            Document doc = dbf.newDocumentBuilder().newDocument();

            Element document = doc.createElement("Document");
            doc.appendChild(document);
            Element fito = doc.createElement("FIToFICstmrCdtTrf");
            document.appendChild(fito);

            Element grpHdr = doc.createElement("GrpHdr");
            grpHdr.appendChild(doc.createElement("MsgId")).appendChild(doc.createTextNode(message.messageId()));
            grpHdr.appendChild(doc.createElement("CreDtTm"))
                    .appendChild(doc.createTextNode(O_FORMAT.format(Instant.now())));
            fito.appendChild(grpHdr);

            Element txInf = doc.createElement("CdtTrfTxInf");
            Element pmtId = doc.createElement("PmtId");
            pmtId.appendChild(doc.createElement("EndToEndId")).appendChild(doc.createTextNode(message.endToEndId()));
            txInf.appendChild(pmtId);

            Element amt = doc.createElement("Amt");
            Element instdAmt = doc.createElement("InstdAmt");
            instdAmt.setAttribute("Ccy", message.currency());
            instdAmt.appendChild(doc.createTextNode(String.valueOf(message.amountMinor())));
            amt.appendChild(instdAmt);
            txInf.appendChild(amt);

            txInf.appendChild(nameElement(doc, "Dbtr", message.debtorName()));
            txInf.appendChild(accountElement(doc, "DbtrAcct", message.debtorAccount()));
            txInf.appendChild(nameElement(doc, "Cdtr", message.creditorName()));
            txInf.appendChild(accountElement(doc, "CdtrAcct", message.creditorAccount()));

            if (message.remittanceInfo() != null) {
                Element rmtInf = doc.createElement("RmtInf");
                rmtInf.appendChild(doc.createElement("Ustrd")).appendChild(doc.createTextNode(message.remittanceInfo()));
                txInf.appendChild(rmtInf);
            }
            fito.appendChild(txInf);

            TransformerFactory tf = TransformerFactory.newInstance();
            tf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            StringWriter sw = new StringWriter();
            var transformer = tf.newTransformer();
            transformer.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "yes");
            transformer.setOutputProperty(OutputKeys.INDENT, "no");
            transformer.transform(new DOMSource(doc), new StreamResult(sw));
            return sw.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Element nameElement(Document doc, String tag, String name) {
        Element el = doc.createElement(tag);
        el.appendChild(doc.createElement("Nm")).appendChild(doc.createTextNode(name));
        return el;
    }

    private static Element accountElement(Document doc, String tag, String account) {
        Element el = doc.createElement(tag);
        Element id = doc.createElement("Id");
        Element othr = doc.createElement("Othr");
        othr.appendChild(doc.createElement("Id")).appendChild(doc.createTextNode(account));
        id.appendChild(othr);
        el.appendChild(id);
        return el;
    }

    /** Parses from XML (external entities disabled). */
    public static Iso20022Message fromXml(String xml) {
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
            dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            dbf.setXIncludeAware(false);
            dbf.setExpandEntityReferences(false);
            Document doc = dbf.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));

            String msgId = firstText(doc, "MsgId");
            String e2e = firstText(doc, "EndToEndId");
            Element amt = firstElement(doc, "InstdAmt");
            long amount = 0;
            String ccy = "";
            if (amt != null) {
                try {
                    amount = Long.parseLong(amt.getTextContent().trim());
                } catch (NumberFormatException ignored) { }
                ccy = amt.getAttribute("Ccy") == null ? "" : amt.getAttribute("Ccy");
            }
            String debtor = firstDescendantText(doc, "Dbtr", "Nm");
            String creditor = firstDescendantText(doc, "Cdtr", "Nm");
            String debtorAcct = firstDescendantText(doc, "DbtrAcct", "Id");
            String creditorAcct = firstDescendantText(doc, "CdtrAcct", "Id");
            String remittance = firstText(doc, "Ustrd");
            if (msgId == null || e2e == null) return null;
            return new Iso20022Message(msgId, e2e, amount, ccy, debtor, creditor,
                    debtorAcct, creditorAcct, remittance);
        } catch (Exception e) {
            return null;
        }
    }

    private static String firstText(Document doc, String tag) {
        org.w3c.dom.NodeList nodes = doc.getElementsByTagName(tag);
        return nodes.getLength() > 0 ? nodes.item(0).getTextContent() : null;
    }

    private static Element firstElement(Document doc, String tag) {
        org.w3c.dom.NodeList nodes = doc.getElementsByTagName(tag);
        return nodes.getLength() > 0 ? (Element) nodes.item(0) : null;
    }

    private static String firstDescendantText(Document doc, String parentTag, String childTag) {
        org.w3c.dom.NodeList parents = doc.getElementsByTagName(parentTag);
        if (parents.getLength() == 0) return "";
        org.w3c.dom.NodeList children = ((Element) parents.item(0)).getElementsByTagName(childTag);
        return children.getLength() > 0 ? children.item(0).getTextContent() : "";
    }
}
