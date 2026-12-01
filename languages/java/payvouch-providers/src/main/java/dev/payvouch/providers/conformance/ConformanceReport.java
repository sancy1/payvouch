package dev.payvouch.providers.conformance;

import java.util.List;
import java.util.stream.Collectors;

/** Aggregate result of running the suite. */
public record ConformanceReport(List<ConformanceCheck> checks) {

    public boolean passed() {
        return checks.stream().allMatch(ConformanceCheck::passed);
    }

    public List<ConformanceCheck> failures() {
        return checks.stream().filter(c -> !c.passed()).toList();
    }

    @Override
    public String toString() {
        long passed = checks.stream().filter(ConformanceCheck::passed).count();
        String base = passed + "/" + checks.size() + " checks passed";
        if (passed()) return base;
        String failures = failures().stream()
                .map(f -> f.name() + ": " + f.detail())
                .collect(Collectors.joining("; "));
        return base + " — failures: " + failures;
    }
}
