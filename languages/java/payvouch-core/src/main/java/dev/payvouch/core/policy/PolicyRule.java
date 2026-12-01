package dev.payvouch.core.policy;

import java.time.Instant;
import java.util.List;

/** A versioned policy rule. */
public record PolicyRule(
        String ruleId,
        String description,
        int version,
        Instant effectiveFrom,
        String reviewedBy,
        String source,
        boolean enabled) {

    public PolicyRule(String ruleId, String description, int version, Instant effectiveFrom,
                      String reviewedBy, String source) {
        this(ruleId, description, version, effectiveFrom, reviewedBy, source, true);
    }
}
