package dev.payvouch.core.intents;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;

/**
 * RFC 8785 (JCS) canonical JSON writer for the JSON subset used by intents:
 * objects, arrays, strings, integers, booleans, null. Non-integer numbers are rejected
 * (canonVersion 1; amounts are strings so no floats appear).
 */
public final class CanonicalJson {
    private CanonicalJson() { }

    public static String write(JsonNode node) {
        StringBuilder sb = new StringBuilder();
        writeValue(sb, node);
        return sb.toString();
    }

    private static void writeValue(StringBuilder sb, JsonNode node) {
        if (node == null || node.isNull()) {
            sb.append("null");
        } else if (node.isObject()) {
            sb.append('{');
            // JCS: object keys sorted by UTF-16 code units (ordinal for ASCII keys)
            java.util.List<String> names = new java.util.ArrayList<>();
            node.fieldNames().forEachRemaining(names::add);
            names.sort(String::compareTo);
            boolean first = true;
            for (String name : names) {
                if (!first) sb.append(',');
                first = false;
                writeString(sb, name);
                sb.append(':');
                writeValue(sb, node.get(name));
            }
            sb.append('}');
        } else if (node.isArray()) {
            sb.append('[');
            boolean first = true;
            for (JsonNode item : node) {
                if (!first) sb.append(',');
                first = false;
                writeValue(sb, item);
            }
            sb.append(']');
        } else if (node.isTextual()) {
            writeString(sb, node.asText());
        } else if (node.isIntegralNumber()) {
            sb.append(node.bigIntegerValue().toString());
        } else if (node.isBoolean()) {
            sb.append(node.booleanValue() ? "true" : "false");
        } else if (node.isNumber()) {
            throw new IllegalStateException("Non-integer numbers are not supported by canonVersion 1.");
        } else {
            throw new IllegalStateException("Unsupported JSON node: " + node.getNodeType());
        }
    }

    /** JCS string escaping: minimal escapes, U+2028/U+2029 escaped, non-ASCII as UTF-8. */
    public static void writeString(StringBuilder sb, String value) {
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\u2028' -> sb.append("\\u2028");
                case '\u2029' -> sb.append("\\u2029");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }

    /** Parses JSON text into a JsonNode for metadata storage. */
    public static JsonNode parse(String json) {
        try {
            return new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid JSON: " + e.getMessage(), e);
        }
    }

    public static ObjectNode objectNode() {
        return new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode();
    }

    public static ArrayNode arrayNode() {
        return new com.fasterxml.jackson.databind.ObjectMapper().createArrayNode();
    }
}
