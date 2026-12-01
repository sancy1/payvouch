package dev.payvouch.core.security;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scans log text for card numbers (Luhn-valid), key prefixes and secret assignments and redacts them.
 * Use before writing any log line that may contain provider responses or user input.
 */
public final class LogRedactor {
    private static final List<String> KEY_PREFIXES = List.of(
            "sk_live_", "sk_test_", "pk_live_", "pk_test_",
            "FLWSECK_TEST-", "FLWSECK_LIVE-", "FLWPUBK_TEST-", "FLWPUBK_LIVE-");

    private static final Pattern CARD_CANDIDATE = Pattern.compile("\\b\\d(?:[ -]?\\d){12,18}\\b");
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile("(?i)(api[_-]?key|secret|token|password)\\s*[:=]\\s*[\"'][^\"']{8,}[\"']");
    private static final Pattern SECRET_ASSIGNMENT_UNQUOTED = Pattern.compile("(?i)(api[_-]?key|secret|token|password)\\s*[:=]\\s*[A-Za-z0-9_\\-+/=.]{8,}");

    private LogRedactor() { }

    public static String redact(String message) {
        if (message == null || message.isEmpty()) return "";
        String result = message;
        for (String prefix : KEY_PREFIXES)
            result = result.replaceAll(Pattern.quote(prefix) + "[A-Za-z0-9_\\-]*", "[REDACTED]");
        Matcher m = SECRET_ASSIGNMENT.matcher(result);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = m.group();
            int idx = indexOfAny(v, ':', '=');
            m.appendReplacement(sb, Matcher.quoteReplacement(v.substring(0, idx + 1) + " [REDACTED]"));
        }
        m.appendTail(sb);
        result = sb.toString();
        Matcher unquoted = SECRET_ASSIGNMENT_UNQUOTED.matcher(result);
        sb = new StringBuilder();
        while (unquoted.find()) {
            String v = unquoted.group();
            int idx = indexOfAny(v, ':', '=');
            unquoted.appendReplacement(sb, Matcher.quoteReplacement(v.substring(0, idx + 1) + " [REDACTED]"));
        }
        unquoted.appendTail(sb);
        result = sb.toString();
        Matcher cards = CARD_CANDIDATE.matcher(result);
        sb = new StringBuilder();
        while (cards.find()) {
            String v = cards.group();
            cards.appendReplacement(sb, Matcher.quoteReplacement(luhnValid(v) ? "[REDACTED]" : v));
        }
        cards.appendTail(sb);
        return sb.toString();
    }

    private static int indexOfAny(String s, char a, char b) {
        int ia = s.indexOf(a), ib = s.indexOf(b);
        if (ia < 0) return ib;
        if (ib < 0) return ia;
        return Math.min(ia, ib);
    }

    private static boolean luhnValid(String digits) {
        StringBuilder clean = new StringBuilder();
        for (char c : digits.toCharArray()) if (Character.isDigit(c)) clean.append(c);
        if (clean.length() < 13 || clean.length() > 19) return false;
        int sum = 0;
        boolean doubleDigit = false;
        for (int i = clean.length() - 1; i >= 0; i--) {
            int d = clean.charAt(i) - '0';
            if (doubleDigit) {
                d *= 2;
                if (d > 9) d -= 9;
            }
            sum += d;
            doubleDigit = !doubleDigit;
        }
        return sum % 10 == 0;
    }
}
