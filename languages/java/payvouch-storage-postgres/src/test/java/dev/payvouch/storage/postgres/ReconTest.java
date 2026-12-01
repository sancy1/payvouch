package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.reconciliation.Camt053Importer;
import dev.payvouch.core.reconciliation.ReconBreak;
import dev.payvouch.core.reconciliation.ReconciliationMatcher;
import dev.payvouch.core.reconciliation.SettlementRecord;
import dev.payvouch.core.storage.TenantContext;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** T-P2.8-S1-U/I/S: reconciliation. */
class ReconTest {

    private static final String SAMPLE_CAMT053 = """
        <?xml version="1.0" encoding="UTF-8"?>
        <Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.02.02">
          <BkToCstmrStmt>
            <Stmt>
              <Ntry>
                <Amt Ccy="NGN">1000.00</Amt>
                <BookgDt><Dt>2026-11-01</Dt></BookgDt>
                <Ustrd>pv-abc123</Ustrd>
              </Ntry>
              <Ntry>
                <Amt Ccy="NGN">2000.00</Amt>
                <BookgDt><Dt>2026-11-02</Dt></BookgDt>
                <Ustrd>pv-def456</Ustrd>
              </Ntry>
              <Ntry>
                <Amt Ccy="NGN">500.00</Amt>
                <BookgDt><Dt>2026-11-03</Dt></BookgDt>
                <Ustrd>pv-ghi789</Ustrd>
              </Ntry>
            </Stmt>
          </BkToCstmrStmt>
        </Document>
        """;

    @BeforeAll
    static void initDb() throws Exception {
        TestDb.init();
    }

    @Test
    void camt053ImportsSampleFile() {
        List<SettlementRecord> records = Camt053Importer.importXml(SAMPLE_CAMT053);
        assertEquals(3, records.size());
        assertEquals("pv-abc123", records.get(0).reference());
        assertEquals(100000, records.get(0).amountMinor());
        assertEquals("NGN", records.get(0).currency());
        assertEquals(LocalDate.of(2026, 11, 1), records.get(0).date());
    }

    @Test
    void camt053RejectsOversizedFile() {
        String huge = "x".repeat(Camt053Importer.MAX_FILE_SIZE_BYTES + 1);
        assertThrows(IllegalStateException.class, () -> Camt053Importer.importXml(huge));
    }

    @Test
    void camt053RejectsInvalidXml() {
        assertThrows(IllegalStateException.class, () -> Camt053Importer.importXml("<not-xml"));
    }

    @Test
    void matcherDetectsSeededMismatches() {
        List<SettlementRecord> external = Camt053Importer.importXml(SAMPLE_CAMT053);
        List<ReconciliationMatcher.InternalRecord> internalRecords = List.of(
                new ReconciliationMatcher.InternalRecord("pv-abc123", 100000, "NGN", LocalDate.of(2026, 11, 1)), // match
                new ReconciliationMatcher.InternalRecord("pv-def456", 250000, "NGN", LocalDate.of(2026, 11, 2)) // amount mismatch
                // pv-ghi789 missing internally
        );
        List<ReconBreak> breaks = ReconciliationMatcher.match(external, internalRecords);
        assertTrue(breaks.stream().anyMatch(b -> b.classification().equals("AMOUNT_MISMATCH")));
        assertTrue(breaks.stream().anyMatch(b -> b.classification().equals("MISSING_INTERNAL")));
    }

    @Test
    void matcherDetectsMissingExternal() {
        List<SettlementRecord> external = Camt053Importer.importXml(SAMPLE_CAMT053);
        List<ReconciliationMatcher.InternalRecord> internalRecords = List.of(
                new ReconciliationMatcher.InternalRecord("pv-abc123", 100000, "NGN", LocalDate.of(2026, 11, 1)),
                new ReconciliationMatcher.InternalRecord("pv-def456", 200000, "NGN", LocalDate.of(2026, 11, 2)),
                new ReconciliationMatcher.InternalRecord("pv-ghi789", 50000, "NGN", LocalDate.of(2026, 11, 3)),
                new ReconciliationMatcher.InternalRecord("pv-extra", 99900, "NGN", LocalDate.of(2026, 11, 4)) // no external match
        );
        List<ReconBreak> breaks = ReconciliationMatcher.match(external, internalRecords);
        assertTrue(breaks.stream().anyMatch(b -> b.classification().equals("MISSING_EXTERNAL")
                && b.reference().equals("pv-extra")));
    }

    private static TenantContext seedTenant() throws Exception {
        UUID tenantId = UUID.randomUUID();
        TestDb.exec("INSERT INTO tenant VALUES (?, now())", TestDb.TEST_DB, tenantId);
        return TenantContext.create(tenantId);
    }

    private static ReconStore store() {
        return new ReconStore(TestDb.conn(TestDb.TEST_DB));
    }

    @Test
    void sampleMonthCloses() throws Exception {
        TenantContext tenant = seedTenant();
        ReconStore store = store();
        store.recordImport(tenant, UUID.randomUUID(), "camt053", "sample.xml", 3).join();

        List<SettlementRecord> external = Camt053Importer.importXml(SAMPLE_CAMT053);
        List<ReconciliationMatcher.InternalRecord> internalRecords = List.of(
                new ReconciliationMatcher.InternalRecord("pv-abc123", 100000, "NGN", LocalDate.of(2026, 11, 1)),
                new ReconciliationMatcher.InternalRecord("pv-def456", 200000, "NGN", LocalDate.of(2026, 11, 2)),
                new ReconciliationMatcher.InternalRecord("pv-ghi789", 50000, "NGN", LocalDate.of(2026, 11, 3))
);
        List<ReconBreak> breaks = ReconciliationMatcher.match(external, internalRecords);
        assertTrue(breaks.isEmpty()); // clean month closes

        assertTrue(store.breakSummary(tenant).join().isEmpty());
    }

    @Test
    void seededMismatchesRecordedAsBreaks() throws Exception {
        TenantContext tenant = seedTenant();
        ReconStore store = store();
        UUID importId = store.recordImport(tenant, UUID.randomUUID(), "camt053", "sample.xml", 3).join();

        List<SettlementRecord> external = Camt053Importer.importXml(SAMPLE_CAMT053);
        List<ReconciliationMatcher.InternalRecord> internalRecords = List.of(
                new ReconciliationMatcher.InternalRecord("pv-abc123", 100000, "NGN", LocalDate.of(2026, 11, 1)),
                new ReconciliationMatcher.InternalRecord("pv-def456", 250000, "NGN", LocalDate.of(2026, 11, 2))
);
        List<ReconBreak> breaks = ReconciliationMatcher.match(external, internalRecords);
        for (ReconBreak b : breaks)
            store.recordBreak(tenant, importId, b).join();

        List<ReconStore.BreakSummary> summary = store.breakSummary(tenant).join();
        assertNotNull(summary);
        assertTrue(summary.stream().anyMatch(s -> s.classification().equals("AMOUNT_MISMATCH")
                && s.state().equals("OPEN")));
        assertTrue(summary.stream().anyMatch(s -> s.classification().equals("MISSING_INTERNAL")
                && s.state().equals("OPEN")));
    }
}
