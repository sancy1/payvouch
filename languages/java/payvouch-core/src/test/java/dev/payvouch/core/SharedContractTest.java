package dev.payvouch.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class SharedContractTest {
    private static Path root() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.isDirectory(dir.resolve("conformance"))) {
            dir = dir.getParent();
        }
        if (dir == null) {
            throw new IllegalStateException("repository root not found");
        }
        return dir;
    }

    @Test
    void executionStatesMatchTheSpecification() throws IOException {
        Set<String> spec = Files.readAllLines(root().resolve("specification/lifecycle-execution.csv")).stream()
                .skip(1).filter(line -> !line.isBlank())
                .map(line -> line.split(",", -1))
                .flatMap(cells -> Stream.of(cells[0], cells[2]))
                .collect(Collectors.toSet());
        Set<String> code = Arrays.stream(ExecutionState.values()).map(Enum::name).collect(Collectors.toSet());
        assertEquals(spec, code);
    }

    @Test
    void sharedScenariosAreVisible() throws IOException {
        try (Stream<Path> files = Files.list(root().resolve("conformance/scenarios"))) {
            assertEquals(16, files.filter(f -> f.getFileName().toString().matches("C-\\d{3}\\.yaml")).count());
        }
    }
}
