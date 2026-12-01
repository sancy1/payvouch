package dev.payvouch.testing;

/** Result of a fake provider call. */
public record FakeOutcome(FakeOutcomeKind kind, String reference, String reason) {

    public FakeOutcome(FakeOutcomeKind kind, String reference) {
        this(kind, reference, null);
    }
}
