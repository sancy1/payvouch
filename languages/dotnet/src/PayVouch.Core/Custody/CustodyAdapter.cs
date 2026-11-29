namespace PayVouch.Core.Custody;

/// <summary>A signing request to a custody provider.</summary>
public sealed record SigningRequest(
    string RequestId,
    string IntentDigest,
    string Payload,
    string Provider,
    DateTimeOffset CreatedAt);

/// <summary>A signing response.</summary>
public sealed record SigningResponse(bool Success, string? Signature, string? Error);

/// <summary>Custody provider interface.</summary>
public interface ICustodyProvider
{
    Task<SigningResponse> SignAsync(SigningRequest request, CancellationToken ct = default);
}

/// <summary>
/// Custody and threshold-signing adapter (PV-51). Sends signing requests to qualified
/// custodians, multi-signature wallets or MPC services under PayVouch approval policy.
/// No private keys or MPC code in the library.
/// </summary>
public static class CustodyAdapter
{
    /// <summary>Creates a signing request with intent digest.</summary>
    public static SigningRequest CreateRequest(string intentDigest, string payload, string provider, DateTimeOffset now)
    {
        return new SigningRequest(
            RequestId: "sign_" + Guid.NewGuid().ToString("N"),
            IntentDigest: intentDigest,
            Payload: payload,
            Provider: provider,
            CreatedAt: now);
    }

    /// <summary>Checks if policy is satisfied before signing.</summary>
    public static bool PolicySatisfied(string intentDigest, string approvedDigest, bool multiPartyApproved)
    {
        return intentDigest == approvedDigest && multiPartyApproved;
    }

    /// <summary>Sends a signing request if policy is satisfied.</summary>
    public static async Task<SigningResponse?> RequestSignatureAsync(
        ICustodyProvider provider,
        SigningRequest request,
        string approvedDigest,
        bool multiPartyApproved,
        CancellationToken ct = default)
    {
        if (!PolicySatisfied(request.IntentDigest, approvedDigest, multiPartyApproved))
            return null; // no signature request without satisfied policy

        return await provider.SignAsync(request, ct);
    }
}
