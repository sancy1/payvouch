package dev.payvouch.providers.conformance;

/** Result of one conformance check. */
public record ConformanceCheck(String name, boolean passed, String detail) {
    public static ConformanceCheck ok(String name) {
        return new ConformanceCheck(name, true, "");
    }

    public static ConformanceCheck ok(String name, String detail) {
        return new ConformanceCheck(name, true, detail);
    }

    public static ConformanceCheck fail(String name, String detail) {
        return new ConformanceCheck(name, false, detail);
    }
}
