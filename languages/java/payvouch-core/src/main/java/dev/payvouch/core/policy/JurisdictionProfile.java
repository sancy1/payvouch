package dev.payvouch.core.policy;

import java.time.Instant;
import java.util.List;

/** A jurisdiction profile with versioned rules. */
public record JurisdictionProfile(
        String jurisdiction,
        int profileVersion,
        Instant effectiveFrom,
        List<PolicyRule> rules) { }
