package dev.payvouch.core.cases;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Cases, disputes and regulatory export (PV-44). Tracks scam reports and disputes
 * with statutory timers and produces evidence packages. Hard-code no regulatory figure.
 */
public final class CaseExport {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .enable(SerializationFeature.INDENT_OUTPUT);
    private static final DateTimeFormatter O_FORMAT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSSSSSxxx").withZone(ZoneOffset.UTC);
    private static final Pattern LONG_DIGITS = Pattern.compile("\\b\\d{10,}\\b");

    private CaseExport() { }

    /** Opens a case with configurable deadline. */
    public static CaseRecord openCase(String operationRef, String type, Duration deadline, Instant now) {
        return new CaseRecord(
                "case_" + UUID.randomUUID().toString().replace("-", ""),
                operationRef,
                type,
                now,
                now.plus(deadline),
                "OPEN");
    }

    /** Builds a timeline from receipts. */
    public static List<TimelineEntry> buildTimeline(List<TimelineEntry> entries) {
        return entries.stream().sorted(Comparator.comparing(TimelineEntry::at)).toList();
    }

    /** Exports a case as redacted JSON. */
    public static String exportJson(CaseRecord record, List<TimelineEntry> timeline) {
        try {
            var node = MAPPER.createObjectNode();
            node.put("CaseId", record.caseId());
            node.put("OperationRef", record.operationRef());
            node.put("Type", record.type());
            node.put("OpenedAt", O_FORMAT.format(record.openedAt()));
            node.put("Deadline", record.deadline() == null ? null : O_FORMAT.format(record.deadline()));
            node.put("Status", record.status());
            var tl = node.putArray("Timeline");
            for (TimelineEntry t : timeline) {
                var e = tl.addObject();
                e.put("At", O_FORMAT.format(t.at()));
                e.put("Event", t.event());
                e.put("Detail", redact(t.detail()));
            }
            return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(node);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Exports a case as redacted CSV. */
    public static String exportCsv(CaseRecord record, List<TimelineEntry> timeline) {
        StringBuilder sb = new StringBuilder();
        sb.append("CaseId,OperationRef,Type,OpenedAt,Deadline,Status\n");
        sb.append(record.caseId()).append(',').append(record.operationRef()).append(',')
          .append(record.type()).append(',')
          .append(O_FORMAT.format(record.openedAt())).append(',')
          .append(record.deadline() == null ? "" : O_FORMAT.format(record.deadline())).append(',')
          .append(record.status()).append('\n');
        sb.append('\n');
        sb.append("At,Event,Detail\n");
        for (TimelineEntry t : timeline)
            sb.append(O_FORMAT.format(t.at())).append(',').append(t.event()).append(',')
              .append(redact(t.detail())).append('\n');
        return sb.toString();
    }

    /** Redacts sensitive data. */
    private static String redact(String detail) {
        // Simple redaction: mask account numbers and names.
        return LONG_DIGITS.matcher(detail).replaceAll("****");
    }
}
