package dev.payvouch.core.idempotency;

/** Validates idempotency keys: 1-200 characters, application-chosen. */
public final class IdempotencyKey {
    public static final int MAX_LENGTH = 200;

    private IdempotencyKey() { }

    public static String validate(String key) {
        if (key == null || key.isEmpty())
            throw new MissingIdempotencyKeyException();
        if (key.length() > MAX_LENGTH)
            throw new IllegalArgumentException("Idempotency key exceeds " + MAX_LENGTH + " characters.");
        if (key.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Idempotency key contains control characters.");
        return key;
    }
}
