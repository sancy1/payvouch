package dev.payvouch.core.actions;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

/**
 * Customer-action orchestration (PV-24). Handles redirects, 3-D Secure challenges,
 * OTP entry, bank-app approval and waiting for a transfer as one typed flow.
 * The library does not run 3-D Secure; it orchestrates the provider-run challenge.
 */
public final class ActionOrchestrator {
    private ActionOrchestrator() { }

    /** Creates a customer action with expiry and resumption token. */
    public static CustomerAction createAction(ActionKind kind, String url, String operationRef, Duration ttl) {
        validateUrl(url);
        return new CustomerAction(
                "act_" + UUID.randomUUID().toString().replace("-", ""),
                kind,
                url,
                Instant.now().plus(ttl),
                UUID.randomUUID().toString().replace("-", ""),
                operationRef);
    }

    /** Checks if an action is expired. */
    public static boolean isExpired(CustomerAction action, Instant now) {
        return !now.isBefore(action.expiresAt());
    }

    /**
     * Validates a return from the customer. Forged returns are rejected:
     * the resumption token must match and the action must not be expired.
     * Server-side confirmation happens separately (PaymentConfirmer).
     */
    public static boolean validateReturn(CustomerAction action, String resumptionCode, Instant now) {
        if (isExpired(action, now)) return false;
        return action.resumptionCode().equals(resumptionCode);
    }

    /**
     * Open-redirect guard: only https URLs, no javascript:, no data:, no protocol-relative.
     */
    public static void validateUrl(String url) {
        if (url == null || url.isBlank()) throw new IllegalArgumentException("URL required");
        URI uri;
        try {
            uri = new URI(url);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid URL", e);
        }
        if (!uri.isAbsolute()) throw new IllegalArgumentException("Invalid URL");
        if (!"https".equalsIgnoreCase(uri.getScheme()))
            throw new IllegalArgumentException("Only https URLs allowed");
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains("javascript:")) throw new IllegalArgumentException("javascript: not allowed");
        if (lower.contains("data:")) throw new IllegalArgumentException("data: not allowed");
        if (url.startsWith("//")) throw new IllegalArgumentException("Protocol-relative URLs not allowed");
    }
}
