package dev.payvouch.storage.postgres;

/** Thrown when an optimistic-concurrency check fails (lost update). */
public class ConcurrencyException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ConcurrencyException(String message) {
        super(message);
    }
}
