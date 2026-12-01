package dev.payvouch.core.security;

import java.util.Objects;

/**
 * A secret value that never prints, serialises or debugs its content.
 * Exposure requires an explicit, searchable {@link #reveal()} call.
 * Memory wiping is best-effort only: the JVM may keep copies; do not rely on wiping
 * for security (see docs/security/invariants.md INV-18).
 */
public final class SecretString {
    private final String value;

    public SecretString(String value) {
        this.value = Objects.requireNonNull(value, "value");
    }

    @Override
    public String toString() { return "[REDACTED]"; }

    /** Explicit, searchable exposure. Every call site is auditable by searching for reveal(. */
    public String reveal() { return value; }

    @Override
    public boolean equals(Object o) {
        return o instanceof SecretString other && value.equals(other.value);
    }

    @Override
    public int hashCode() { return value.hashCode(); }
}
