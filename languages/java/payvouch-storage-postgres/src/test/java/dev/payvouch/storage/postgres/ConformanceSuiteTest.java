package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.providers.conformance.ProviderConformanceSuite;
import dev.payvouch.testing.FakeProvider;
import org.junit.jupiter.api.Test;

/** The public conformance suite must pass against the reference fake adapter —
 * proving third parties can run the same checks against their own adapters. */
class ConformanceSuiteTest {

    @Test
    void fakeProviderPassesPublicConformanceSuite() {
        var report = ProviderConformanceSuite.run(FakeProvider::new).join();
        assertTrue(report.passed(), report.toString());
    }
}
