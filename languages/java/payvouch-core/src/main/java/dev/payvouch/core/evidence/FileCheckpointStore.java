package dev.payvouch.core.evidence;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * Stores checkpoints outside the database (one JSON file per checkpoint).
 * Whole-chain replacement is detected by comparing the recomputed head to the
 * latest trusted checkpoint (specification/evidence.md V-EV-5).
 */
public final class FileCheckpointStore {
    private final Path directory;
    private final ObjectMapper mapper;

    public FileCheckpointStore(String directory) {
        this.directory = Path.of(directory);
        try {
            Files.createDirectories(this.directory);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        this.mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    public void save(Checkpoint checkpoint) {
        try {
            Files.writeString(pathFor(checkpoint.tenantId(), checkpoint.seq()),
                    mapper.writeValueAsString(checkpoint));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    public Checkpoint latest(UUID tenantId) {
        if (!Files.isDirectory(directory)) return null;
        String prefix = tenantId.toString().replace("-", "") + "-";
        try (Stream<Path> files = Files.list(directory)) {
            List<Path> matches = files
                    .filter(p -> p.getFileName().toString().startsWith(prefix)
                            && p.getFileName().toString().endsWith(".json"))
                    .filter(p -> isNumericSeq(p.getFileName().toString()))
                    .sorted(Comparator.comparingLong(p -> seqOf(p.getFileName().toString())))
                    .toList();
            if (matches.isEmpty()) return null;
            Path latest = matches.get(matches.size() - 1);
            return mapper.readValue(Files.readString(latest), Checkpoint.class);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
    private static boolean isNumericSeq(String fileName) {
        String base = fileName.substring(0, fileName.length() - ".json".length());
        String seq = base.substring(base.lastIndexOf('-') + 1);
        return seq.chars().allMatch(Character::isDigit) && !seq.isEmpty();
    }

    private static long seqOf(String fileName) {
        String base = fileName.substring(0, fileName.length() - ".json".length());
        return Long.parseLong(base.substring(base.lastIndexOf('-') + 1));
    }

    private Path pathFor(UUID tenantId, long seq) {
        return directory.resolve(String.format("%s-%020d.json",
                tenantId.toString().replace("-", ""), seq));
    }
}
