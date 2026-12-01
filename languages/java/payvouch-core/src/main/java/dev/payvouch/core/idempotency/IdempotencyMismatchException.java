package dev.payvouch.core.idempotency;

/** 422 idempotency_mismatch: same key, different fingerprint. */
public class IdempotencyMismatchException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public IdempotencyMismatchException() { super("idempotency_mismatch"); }
}
