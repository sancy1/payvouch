package dev.payvouch.core.idempotency;

/** 400 missing_idempotency_key. */
public class MissingIdempotencyKeyException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public MissingIdempotencyKeyException() { super("missing_idempotency_key"); }
}
