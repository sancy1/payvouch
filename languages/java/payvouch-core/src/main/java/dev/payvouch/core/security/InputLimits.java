package dev.payvouch.core.security;

import java.net.URI;
import java.util.List;

/** Input limits and outbound allow-list. */
public final class InputLimits {
    /** Max request body size (bytes). */
    public static final int MAX_BODY_SIZE = 1_048_576; // 1 MB

    /** Max string length for inputs. */
    public static final int MAX_STRING_LENGTH = 4096;

    private InputLimits() { }

    /** Validates input length. */
    public static boolean isValidLength(String input) {
        return input == null || input.length() <= MAX_STRING_LENGTH;
    }

    /** Outbound allow-list: only https to allowed hosts. */
    public static boolean isAllowedOutbound(String url, List<String> allowedHosts) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (Exception e) {
            return false;
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) return false;
        String host = uri.getHost();
        if (host == null) return false;
        return allowedHosts.stream().anyMatch(h -> host.equalsIgnoreCase(h));
    }
}
