package dev.payvouch.core.evidence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T-P4.4-S1-U/I/S: portable payment evidence receipt (ported from dotnet EvidenceReceiptTests). */
class EvidenceReceiptTest {

    private static List<EvidenceRecord> records() {
        return List.of(
                new EvidenceRecord("intent", "op-1", "amount=10000|currency=NGN"),
                new EvidenceRecord("approval", "appr-1", "digest=abc"),
                new EvidenceRecord("risk", "risk-1", "decision=allow"),
                new EvidenceRecord("attempt", "att-1", "provider=fake|status=accepted"));
    }

    @Test
    void tamperAndDisclosure() {
        EvidenceReceipt receipt = EvidenceReceiptService.create(records(), "secret");
        assertTrue(EvidenceReceiptService.verify(receipt, "secret"));

        List<EvidenceRecord> tamperedRecords = new ArrayList<>();
        for (EvidenceRecord r : receipt.records()) {
            if (r.id().equals("op-1"))
                tamperedRecords.add(new EvidenceRecord(r.type(), r.id(), "amount=99999"));
            else
                tamperedRecords.add(r);
        }
        EvidenceReceipt tampered = new EvidenceReceipt(
                receipt.receiptId(), tamperedRecords, receipt.signature(), receipt.salt());
        assertFalse(EvidenceReceiptService.verify(tampered, "secret"));

        assertFalse(EvidenceReceiptService.verify(receipt, "wrong"));
    }

    @Test
    void exportAndVerifySmoke() {
        EvidenceReceipt receipt = EvidenceReceiptService.create(records(), "secret");
        assertTrue(EvidenceReceiptService.verify(receipt, "secret"));
        assertEquals(4, receipt.records().size());
    }
}
