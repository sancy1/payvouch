package dev.payvouch.core.cases;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T-P4.5-S1-U/I/S: cases, disputes and regulatory export (ported from dotnet CaseExportTests). */
class CaseExportTest {

    @Test
    void deadlineCalculation() {
        Instant now = Instant.now();
        Duration deadline = Duration.ofDays(30);
        CaseRecord record = CaseExport.openCase("op-1", "DISPUTE", deadline, now);
        assertEquals(now.plus(deadline), record.deadline());
        assertEquals("OPEN", record.status());
    }

    @Test
    void export() {
        Instant now = Instant.now();
        CaseRecord record = CaseExport.openCase("op-1", "DISPUTE", Duration.ofDays(30), now);
        List<TimelineEntry> timeline = List.of(
                new TimelineEntry(now.minus(Duration.ofMinutes(10)), "intent", "payment created"),
                new TimelineEntry(now.minus(Duration.ofMinutes(5)), "webhook", "provider confirmed"));
        String json = CaseExport.exportJson(record, timeline);
        assertTrue(json.contains("case_"));
        assertTrue(json.contains("DISPUTE"));

        String csv = CaseExport.exportCsv(record, timeline);
        assertTrue(csv.contains("CaseId"));
        assertTrue(csv.contains("At,Event,Detail"));
    }

    @Test
    void openAndExportACaseSmoke() {
        Instant now = Instant.now();
        CaseRecord record = CaseExport.openCase("op-1", "SCAM_REPORT", Duration.ofDays(7), now);
        List<TimelineEntry> timeline = List.of(new TimelineEntry(now, "opened", "case opened"));
        String json = CaseExport.exportJson(record, timeline);
        assertTrue(json.contains("SCAM_REPORT"));
    }
}
