namespace PayVouch.Core.Auth;

/// <summary>Identity provider adapter. No WebAuthn implementation here.</summary>
public interface IIdentityProvider
{
    Task<AuthResult> AuthenticateAsync(string userRef, CancellationToken cancellationToken = default);
    Task<AuthResult> StepUpAsync(string userRef, string challengeRef, CancellationToken cancellationToken = default);
}

/// <summary>WebAuthn adapter interface. Mature library implements this; we do not implement WebAuthn.</summary>
public interface IWebAuthnAdapter
{
    Task<WebAuthnResult> BeginRegistrationAsync(string userRef, CancellationToken cancellationToken = default);
    Task<WebAuthnResult> FinishRegistrationAsync(string userRef, string credentialId, CancellationToken cancellationToken = default);
    Task<WebAuthnResult> BeginAuthenticationAsync(string userRef, CancellationToken cancellationToken = default);
    Task<WebAuthnResult> FinishAuthenticationAsync(string userRef, string credentialId, CancellationToken cancellationToken = default);
}

/// <summary>Authentication result as evidence.</summary>
public sealed record AuthResult(bool Success, string Method, string? EvidenceRef, string? FailureReason);

/// <summary>WebAuthn result.</summary>
public sealed record WebAuthnResult(bool Success, string? CredentialId, string? ChallengeRef, string? FailureReason);

/// <summary>
/// Step-up policy (PV-27). Decides when step-up authentication is required.
/// Failed challenge never reaches the provider.
/// </summary>
public static class StepUpPolicy
{
    /// <summary>Requires step-up for amounts above threshold or sensitive operations.</summary>
    public static bool RequiresStepUp(long amountMinor, bool isSensitiveOperation)
    {
        const long StepUpThreshold = 50000; // 500.00 in minor units
        return amountMinor > StepUpThreshold || isSensitiveOperation;
    }

    /// <summary>
    /// Orchestrates step-up: if required, runs the challenge; failed challenge never reaches provider.
    /// </summary>
    public static async Task<AuthResult> OrchestrateStepUpAsync(
        IIdentityProvider identityProvider,
        string userRef,
        long amountMinor,
        bool isSensitiveOperation,
        CancellationToken cancellationToken = default)
    {
        if (!RequiresStepUp(amountMinor, isSensitiveOperation))
            return new AuthResult(true, "none", null, null);

        var result = await identityProvider.StepUpAsync(userRef, "stepup-" + Guid.NewGuid().ToString("N"), cancellationToken).ConfigureAwait(false);
        // Failed challenge: result.Success == false; caller must not proceed to provider.
        return result;
    }
}
