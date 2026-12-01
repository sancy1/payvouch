package dev.payvouch.core.money;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * ISO 4217 currency with its minor-unit exponent, loaded from the shared data file
 * currencies.json (classpath resource). Codes with no minor unit are rejected.
 */
public final class Currency {
    private static final Map<String, Integer> TABLE = loadTable();

    private final String code;
    private final int exponent;

    private Currency(String code, int exponent) {
        this.code = code;
        this.exponent = exponent;
    }

    public String code() { return code; }
    public int exponent() { return exponent; }

    private static Map<String, Integer> loadTable() {
        Map<String, Integer> map = new HashMap<>();
        try (InputStream in = Currency.class.getResourceAsStream("/currencies.json")) {
            if (in == null) throw new IllegalStateException("currencies.json resource missing");
            JsonNode root = new ObjectMapper().readTree(in);
            JsonNode currencies = root.get("currencies");
            currencies.fields().forEachRemaining(e -> {
                JsonNode v = e.getValue();
                map.put(e.getKey(), v.isNull() ? null : v.asInt());
            });
        } catch (IOException e) {
            throw new ExceptionInInitializerError(e);
        }
        return java.util.Collections.unmodifiableMap(map);
    }

    /** Creates a currency from an ISO 4217 code. Rejects unknown codes and codes with no minor unit. */
    public static Currency fromCode(String code) {
        if (code == null || code.length() != 3 || !code.chars().allMatch(c -> c >= 'A' && c <= 'Z'))
            throw new IllegalArgumentException("Invalid currency code '" + code + "': must be three uppercase letters.");
        if (!TABLE.containsKey(code))
            throw new IllegalArgumentException("Unknown currency code '" + code + "'.");
        Integer exponent = TABLE.get(code);
        if (exponent == null)
            throw new IllegalArgumentException("Currency '" + code + "' has no minor unit and cannot represent money.");
        return new Currency(code, exponent);
    }

    @Override public boolean equals(Object o) {
        return o instanceof Currency other && code.equals(other.code);
    }
    @Override public int hashCode() { return code.hashCode(); }
    @Override public String toString() { return code; }
}
