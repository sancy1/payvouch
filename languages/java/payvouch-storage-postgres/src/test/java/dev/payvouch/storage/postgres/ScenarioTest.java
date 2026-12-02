package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.security.SecretString;
import dev.payvouch.testing.FakeBehaviour;
import dev.payvouch.testing.FakeOutcomeKind;
import dev.payvouch.testing.FakeProvider;
import dev.payvouch.testing.scenarios.IScenarioEngine;
import dev.payvouch.testing.scenarios.Scenario;
import dev.payvouch.testing.scenarios.ScenarioFormatException;
import dev.payvouch.testing.scenarios.ScenarioLoader;
import dev.payvouch.testing.scenarios.ScenarioEngine;
import dev.payvouch.testing.scenarios.ScenarioRunReport;
import dev.payvouch.testing.scenarios.ScenarioRunResult;
import dev.payvouch.testing.scenarios.ScenarioRunner;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** T-P1.2-S1-U/I/S: scenario runner, fake provider, failure laboratory. */
class ScenarioTest {

    private static Path coreClassesDir() {
        Path dir = Paths.get("payvouch-core", "target", "classes");
        if (!Files.isDirectory(dir))
            dir = Paths.get("..", "payvouch-core", "target", "classes");
        return dir;
    }

    private static String scenariosDir() {
        Path dir = Paths.get("").toAbsolutePath();
        while (dir != null) {
            Path candidate = dir.resolve("conformance");
            if (Files.isDirectory(candidate)) return candidate.resolve("scenarios").toString();
            dir = dir.getParent();
        }
        throw new IllegalStateException("conformance/ not found above " + Paths.get("").toAbsolutePath());
    }

    @Test
    void loaderParsesAllKitScenarios() {
        List<Scenario> scenarios = ScenarioLoader.loadDirectory(scenariosDir());
        assertEquals(16, scenarios.size());
        for (Scenario s : scenarios)
            assertTrue(s.id().matches("^C-\\d{3}$"), s.id());
    }

    @Test
    void loaderRejectsBadScenarios() {
        assertThrows(ScenarioFormatException.class, () -> ScenarioLoader.load(
                "id: X-1\nphase: 1\ntitle: t\nfeatures: [PV-01]\ngiven: ['provider: accept']\nwhen: ['x']\nexpect: {a: 1}\nfrom_reference_demo: true\n"));
        assertThrows(ScenarioFormatException.class, () -> ScenarioLoader.load(
                "id: C-099\nphase: 9\ntitle: t\nfeatures: [PV-01]\ngiven: ['provider: accept']\nwhen: ['x']\nexpect: {a: 1}\nfrom_reference_demo: true\n"));
        assertThrows(ScenarioFormatException.class, () -> ScenarioLoader.load(
                "id: C-099\nphase: 1\ntitle: t\nfeatures: []\ngiven: ['provider: accept']\nwhen: ['x']\nexpect: {a: 1}\nfrom_reference_demo: true\n"));
    }

    @Test
    void fakeProviderHonoursScripts() {
        FakeProvider provider = new FakeProvider();
        provider.script("r1", FakeBehaviour.Reject);
        provider.script("r2", FakeBehaviour.LoseResponse);
        provider.script("r3", FakeBehaviour.NotFound);

        assertEquals(FakeOutcomeKind.Rejected, provider.callAsync("r1", "p").join().kind());
        assertThrows(CompletionException.class, () -> provider.callAsync("r2", "p").join());
        assertEquals(FakeOutcomeKind.NotFound, provider.callAsync("r3", "p").join().kind());
        assertEquals(FakeOutcomeKind.Accepted, provider.callAsync("r4", "p").join().kind()); // default
        assertEquals(4, provider.callCount());
        assertEquals(FakeOutcomeKind.Accepted, provider.query("r4").kind());
    }

    @Test
    void phase1ScenariosPassWithRealEngine() {
        List<Scenario> scenarios = ScenarioLoader.loadDirectory(scenariosDir());
        List<Scenario> phase1 = scenarios.stream()
                .filter(s -> s.phase() == 1 && List.of("C-001", "C-002", "C-003", "C-004", "C-005").contains(s.id()))
                .toList();
        assertEquals(5, phase1.size());
        for (Scenario scenario : phase1) {
            ScenarioRunReport report = ScenarioRunner.run(scenario, new ScenarioEngine()).join();
            assertTrue(report.passed, scenario.id() + " failures: " + report.failures);
        }
    }

    @Test
    void allScenariosPassWithRealEngine() {
        List<Scenario> scenarios = ScenarioLoader.loadDirectory(scenariosDir());
        assertEquals(16, scenarios.size());
        for (Scenario scenario : scenarios) {
            ScenarioRunReport report = ScenarioRunner.run(scenario, new ScenarioEngine()).join();
            assertTrue(report.passed, scenario.id() + " failures: " + report.failures);
        }
    }

    @Test
    void c006IsMarkedPhase2() throws Exception {
        Scenario c006 = ScenarioLoader.load(
                Files.readString(Paths.get(scenariosDir(), "C-006.yaml")));
        assertEquals(2, c006.phase());
    }

    private static final class StubEngine implements IScenarioEngine {
        @Override
        public CompletableFuture<ScenarioRunResult> execute(Scenario scenario,
                                                            dev.payvouch.testing.scenarios.ScenarioContext context) {
            ScenarioRunResult result = new ScenarioRunResult();
            for (var entry : scenario.expect().entrySet())
                result.metrics.put(entry.getKey(), entry.getValue());
            return CompletableFuture.completedFuture(result);
        }
    }

    @Test
    void smokeOneScenarioEndToEndAgainstAStub() throws Exception {
        Scenario c001 = ScenarioLoader.load(
                Files.readString(Paths.get(scenariosDir(), "C-001.yaml")));
        ScenarioRunReport report = ScenarioRunner.run(c001, new StubEngine()).join();
        assertTrue(report.passed, String.join("; ", report.failures));
    }

    @Test
    void coreDoesNotReferenceTheTestingAssembly() throws Exception {
        // The core module must not depend on the testing module: scan compiled core
        // class files for references to dev.payvouch.testing.
        Path coreClasses = coreClassesDir();
        assertTrue(Files.isDirectory(coreClasses), "payvouch-core classes not compiled");
        byte[] needle = "dev/payvouch/testing".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        List<String> offenders = new java.util.ArrayList<>();
        try (Stream<Path> paths = Files.walk(coreClasses)) {
            for (Path p : paths.filter(f -> f.toString().endsWith(".class")).toList()) {
                byte[] bytes = Files.readAllBytes(p);
                if (contains(bytes, needle)) offenders.add(coreClasses.relativize(p).toString());
            }
        }
        assertTrue(offenders.isEmpty(), "core references testing module: " + offenders);
    }

    private static boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++)
                if (haystack[i + j] != needle[j]) continue outer;
            return true;
        }
        return false;
    }
}
