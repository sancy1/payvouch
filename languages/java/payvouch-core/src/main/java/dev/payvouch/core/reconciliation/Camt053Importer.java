package dev.payvouch.core.reconciliation;

import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

/**
 * camt.053 importer (ISO 20022). Treats files as hostile input: size limits,
 * strict parsing, no external entities.
 */
public final class Camt053Importer {
    public static final int MAX_FILE_SIZE_BYTES = 10 * 1024 * 1024; // 10 MB
    public static final int MAX_ENTRIES = 100_000;

    private Camt053Importer() { }

    public static List<SettlementRecord> importXml(String xml, String source) {
        if (xml == null || xml.isBlank()) throw new IllegalArgumentException("empty file");
        if (xml.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_FILE_SIZE_BYTES)
            throw new IllegalStateException("file exceeds size limit");

        Document doc;
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
            dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            dbf.setXIncludeAware(false);
            dbf.setExpandEntityReferences(false);
            dbf.setNamespaceAware(false);
            doc = dbf.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        } catch (Exception ex) {
            throw new IllegalStateException("invalid XML", ex);
        }

        List<SettlementRecord> records = new ArrayList<>();
        // camt.053: Ntry elements under BkToCstmrStmt/Stmt/Ntry
        collectNtry(doc.getDocumentElement(), records, source);
        return records;
    }

    public static List<SettlementRecord> importXml(String xml) {
        return importXml(xml, "camt053");
    }

    private static void collectNtry(Node node, List<SettlementRecord> records, String source) {
        if (node.getNodeType() == Node.ELEMENT_NODE
                && "Ntry".equals(node.getLocalName() != null ? node.getLocalName() : node.getNodeName())) {
            if (records.size() >= MAX_ENTRIES) throw new IllegalStateException("too many entries");
            SettlementRecord record = parseNtry((Element) node, source);
            if (record != null) records.add(record);
        }
        NodeList children = node.getChildNodes();
        for (int i = 0; i < children.getLength(); i++)
            collectNtry(children.item(i), records, source);
    }

    private static SettlementRecord parseNtry(Element ntry, String source) {
        // Amount: Amt > CcyAmt or Amt (with Ccy attribute)
        Element amtEl = firstDescendant(ntry, "Amt");
        if (amtEl == null) return null;
        String currency = amtEl.hasAttribute("Ccy") ? amtEl.getAttribute("Ccy")
                : firstDescendantText(amtEl, "Ccy");
        if (currency == null) currency = "";
        BigDecimal amount;
        try {
            amount = new BigDecimal(amtEl.getTextContent().trim());
        } catch (NumberFormatException e) {
            return null;
        }
        long amountMinor = amount.multiply(BigDecimal.valueOf(100)).setScale(0, RoundingMode.DOWN).longValue();

        // Date: BookgDt or ValDt
        Element dateEl = firstDescendant(ntry, "BookgDt");
        if (dateEl == null) dateEl = firstDescendant(ntry, "ValDt");
        String dateText = dateEl == null ? "" : firstDescendantText(dateEl, "Dt");
        if (dateText == null || dateText.isEmpty()) dateText = dateEl == null ? "" : dateEl.getTextContent();
        LocalDate date;
        try {
            date = LocalDate.parse(dateText.trim().substring(0, Math.min(10, dateText.trim().length())));
        } catch (Exception e) {
            return null;
        }

        // Reference: Ustrd or EndToEndId or TxId
        String reference = firstDescendantText(ntry, "Ustrd");
        if (reference == null || reference.isEmpty()) reference = firstDescendantText(ntry, "EndToEndId");
        if (reference == null || reference.isEmpty()) reference = firstDescendantText(ntry, "TxId");
        if (reference == null) reference = "";

        return new SettlementRecord(reference, amountMinor, currency, date, source);
    }

    private static Element firstDescendant(Element root, String localName) {
        NodeList all = root.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Node n = all.item(i);
            String name = n.getLocalName() != null ? n.getLocalName() : n.getNodeName();
            if (localName.equals(name)) return (Element) n;
        }
        return null;
    }

    private static String firstDescendantText(Element root, String localName) {
        Element el = firstDescendant(root, localName);
        return el == null ? null : el.getTextContent();
    }
}
