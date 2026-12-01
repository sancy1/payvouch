package dev.payvouch.core.declines;

import java.util.Locale;
import java.util.Set;

/**
 * Classifies provider declines. Conservative defaults with a dated source
 * (specification/errors.csv + specification/budget.md, 2026-11-29).
 * Hard declines are never retried on any provider. Authentication-required declines
 * need customer action, not a retry. Unknown declines are treated as soft per
 * errors.csv ("treat as soft; never as success") but are audited as Unknown.
 */
public final class DeclineClassifier {
    public static final String SOURCE = "specification/errors.csv + specification/budget.md (2026-11-29)";

    // Conservative default mapping. Provider-specific tables arrive with reviewed profiles.
    private static final Set<String> HARD_CODES = Set.of(
            "fraud", "fraudulent", "invalid_account", "invalid_card", "card_declined_fraud",
            "do_not_honor", "lost_card", "stolen_card", "pickup_card");

    private static final Set<String> SOFT_CODES = Set.of(
            "insufficient_funds", "issuer_timeout", "issuer_unavailable", "try_again_later",
            "processing_error", "card_velocity_exceeded");

    private static final Set<String> AUTH_CODES = Set.of(
            "authentication_required", "3ds_required", "cardholder_authentication");

    private DeclineClassifier() { }

    public static DeclineDecision classify(String providerCode, String providerMessage) {
        String code = providerCode == null ? "" : providerCode.toLowerCase(Locale.ROOT);
        if (HARD_CODES.contains(code))
            return new DeclineDecision(DeclineClass.HARD, false, "hard decline: " + code, SOURCE);
        if (AUTH_CODES.contains(code))
            return new DeclineDecision(DeclineClass.AUTHENTICATION_REQUIRED, false,
                    "authentication required: " + code, SOURCE);
        if (SOFT_CODES.contains(code))
            return new DeclineDecision(DeclineClass.SOFT, true, "soft decline: " + code, SOURCE);
        // Unclassified: treat as soft per errors.csv, but audit as Unknown.
        return new DeclineDecision(DeclineClass.UNKNOWN, true, "unclassified decline: " + code, SOURCE);
    }
}
