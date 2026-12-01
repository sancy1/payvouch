package dev.payvouch.core.mandates;

import java.time.Instant;

/** A mandate for delegated, agent or device payments. */
public record Mandate(
        String mandateId,
        String principalRef, // person or organization
        String agentRef, // agent or device
        long maxPerPaymentMinor,
        long maxPerPeriodMinor,
        String allowedPayee,
        String allowedCategory,
        Instant expiresAt,
        String deviceId,
        long approvalThresholdMinor,
        boolean revoked) {

    public Mandate(String mandateId, String principalRef, String agentRef,
                   long maxPerPaymentMinor, long maxPerPeriodMinor, String allowedPayee,
                   String allowedCategory, Instant expiresAt, String deviceId,
                   long approvalThresholdMinor) {
        this(mandateId, principalRef, agentRef, maxPerPaymentMinor, maxPerPeriodMinor,
                allowedPayee, allowedCategory, expiresAt, deviceId, approvalThresholdMinor, false);
    }
}
