package dev.payvouch.provider.privy;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * RFC 8785 (JSON Canonicalization Scheme) subset sufficient for Privy authorization
 * signature payloads: objects sorted by key (UTF-16 code units), minimal separators,
 * strings escaped per JSON with raw non-ASCII, numbers emitted as raw text.
 * Spec: https://www.rfc-editor.org/rfc/rfc8785 (read 2026-11-29)
 */
public final class CanonicalJson {
    private CanonicalJson() { }

    public static String canonicalize(JsonNode element) {
        StringBuilder sb = new StringBuilder();
        write(element, sb);
        return sb.toString();
    }

    private static void write(JsonNode e, StringBuilder sb) {
        if (e.isObject()) {
            sb.append('{');
            List<Map.Entry<String, JsonNode>> props = new ArrayList<>();
            e.fields().forEachRemaining(props::add);
            props.sort(Comparator.comparing(Map.Entry::getKey));
            boolean first = true;
            for (Map.Entry<String, JsonNode> prop : props) {
                if (!first) sb.append(',');
                first = false;
                writeString(prop.getKey(), sb);
                sb.append(':');
                write(prop.getValue(), sb);
            }
            sb.append('}');
        } else if (e.isArray()) {
            sb.append('[');
            int i = 0;
            for (JsonNode item : e) {
                if (i++ > 0) sb.append(',');
                write(item, sb);
            }
            sb.append(']');
        } else if (e.isTextual()) {
            writeString(e.asText(), sb);
        } else if (e.isNumber()) {
            sb.append(e.asText());
        } else if (e.isBoolean()) {
            sb.append(e.asBoolean() ? "true" : "false");
        } else if (e.isNull()) {
            sb.append("null");
        } else {
            throw new IllegalStateException("Unsupported JSON kind: " + e.getNodeType());
        }
    }

    private static void writeString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }
}
