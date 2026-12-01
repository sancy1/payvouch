namespace PayVouch.Core.Mandates;

/// <summary>A mandate for delegated, agent or device payments.</summary>
public sealed record Mandate(
    string MandateId,
    string PrincipalRef, // person or organization
    string AgentRef, // agent or device
    long MaxPerPaymentMinor,
    long MaxPerPeriodMinor,
    string? AllowedPayee,
    string? AllowedCategory,
    DateTimeOffset ExpiresAt,
    string? DeviceId,
    long ApprovalThresholdMinor,
    bool Revoked = false);

/// <summary>A payment request under a mandate.</summary>
public sealed record MandateRequest(
    string MandateId,
    long AmountMinor,
    string PayeeRef,
    string? Category,
    string? DeviceId,
    DateTimeOffset Now);

/// <summary>
/// Delegated, agent and device mandates (PV-31). Lets a person, application, AI agent
/// or connected device pay within a signed, limited, revocable mandate. Agent text is
/// untrusted input.
/// </summary>
public static class MandateService
{
    /// <summary>Checks if a request is within mandate limits.</summary>
    public static bool IsWithinLimits(Mandate mandate, MandateRequest request, long periodTotalMinor)
    {
        if (mandate.Revoked) return false;
        if (request.Now > mandate.ExpiresAt) return false;
        if (request.AmountMinor <= 0) return false;
        if (request.AmountMinor > mandate.MaxPerPaymentMinor) return false;
        if (periodTotalMinor + request.AmountMinor > mandate.MaxPerPeriodMinor) return false;
        if (mandate.AllowedPayee is not null && request.PayeeRef != mandate.AllowedPayee) return false;
        if (mandate.AllowedCategory is not null && request.Category != mandate.AllowedCategory) return false;
        if (mandate.DeviceId is not null && request.DeviceId != mandate.DeviceId) return false;
        return true;
    }

    /// <summary>Checks if human approval is required.</summary>
    public static bool RequiresApproval(Mandate mandate, MandateRequest request)
    {
        return request.AmountMinor > mandate.ApprovalThresholdMinor;
    }

    /// <summary>Revokes a mandate.</summary>
    public static Mandate Revoke(Mandate mandate)
    {
        return mandate with { Revoked = true };
    }
}
