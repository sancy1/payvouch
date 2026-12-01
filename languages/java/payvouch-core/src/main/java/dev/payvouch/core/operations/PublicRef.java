package dev.payvouch.core.operations;

import java.security.SecureRandom;
import java.util.regex.Pattern;

/**
 * Human-readable, provider-safe public reference: pv- + 32 lowercase hex chars (128 bits).
 * NOT a security token; tenant checks always apply (INV-14).
 */
public final class PublicRef {
    private static final Pattern PATTERN = Pattern.compile("^pv-[0-9a-f]{32}$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final String value;

    private PublicRef(String value) { this.value = value; }

    public String value() { return value; }

    public static PublicRef parse(String value) {
        if (value == null || !PATTERN.matcher(value).matches())
            throw new IllegalArgumentException("Invalid public reference '" + value + "': expected pv- + 32 lowercase hex chars.");
        return new PublicRef(value);
    }

    /** Generates a new random public reference (128 bits from a CSPRNG). */
    public static PublicRef newRef() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        StringBuilder sb = new StringBuilder("pv-");
        for (byte b : bytes) {
            sb.append(HEX[(b >> 4) & 0xF]);
            sb.append(HEX[b & 0xF]);
        }
        return new PublicRef(sb.toString());
    }

    @Override public String toString() { return value; }
    @Override public boolean equals(Object o) { return o instanceof PublicRef other && value.equals(other.value); }
    @Override public int hashCode() { return value.hashCode(); }
}
