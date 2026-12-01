package dev.payvouch.core.mandates;

/**
 * Delegated, agent and device mandates (PV-31). Lets a person, application, AI agent
 * or connected device pay within a signed, limited, revocable mandate. Agent text is
 * untrusted input.
 */
public final class MandateService {
    private MandateService() { }

    /** Checks if a request is within mandate limits. */
    public static boolean isWithinLimits(Mandate mandate, MandateRequest request, long periodTotalMinor) {
        if (mandate.revoked()) return false;
        if (request.now().isAfter(mandate.expiresAt())) return false;
        if (request.amountMinor() > mandate.maxPerPaymentMinor()) return false;
        if (periodTotalMinor + request.amountMinor() > mandate.maxPerPeriodMinor()) return false;
        if (mandate.allowedPayee() != null && !request.payeeRef().equals(mandate.allowedPayee())) return false;
        if (mandate.allowedCategory() != null && !java.util.Objects.equals(request.category(), mandate.allowedCategory())) return false;
        if (mandate.deviceId() != null && !java.util.Objects.equals(request.deviceId(), mandate.deviceId())) return false;
        return true;
    }

    /** Checks if human approval is required. */
    public static boolean requiresApproval(Mandate mandate, MandateRequest request) {
        return request.amountMinor() > mandate.approvalThresholdMinor();
    }

    /** Revokes a mandate. */
    public static Mandate revoke(Mandate mandate) {
        return new Mandate(mandate.mandateId(), mandate.principalRef(), mandate.agentRef(),
                mandate.maxPerPaymentMinor(), mandate.maxPerPeriodMinor(), mandate.allowedPayee(),
                mandate.allowedCategory(), mandate.expiresAt(), mandate.deviceId(),
                mandate.approvalThresholdMinor(), true);
    }
}
