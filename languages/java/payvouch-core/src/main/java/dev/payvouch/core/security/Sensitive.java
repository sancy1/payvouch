package dev.payvouch.core.security;

import java.util.Objects;

/**
 * Wrapper for sensitive personal data (payee names, references). Prints as redacted;
 * exposure requires an explicit {@link #reveal()} call.
 */
public final class Sensitive<T> {
    private final T value;

    public Sensitive(T value) {
        this.value = Objects.requireNonNull(value);
    }

    @Override
    public String toString() { return "[REDACTED]"; }

    /** Explicit, searchable exposure. */
    public T reveal() { return value; }

    @Override
    public boolean equals(Object o) {
        return o instanceof Sensitive<?> other && Objects.equals(value, other.value);
    }

    @Override
    public int hashCode() { return Objects.hashCode(value); }
}
