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
    /// <summary>
    /// Requires step-up for amounts above threshold or sensitive operations.
    /// The threshold is 500 major units of the given currency (minor units are derived
    /// from the ISO 4217 exponent), so it is not off by orders of magnitude across
    /// currencies. Pass <paramref name="currency"/> for accurate conversion; when null,
    /// exponent 2 is assumed (backward compatible).
    /// </summary>
    public static bool RequiresStepUp(long amountMinor, bool isSensitiveOperation, string? currency = null)
    {
        var thresholdMinor = CurrencyUnits.ToMinorUnits(500m, currency);
        return amountMinor > thresholdMinor || isSensitiveOperation;
    }

    /// <summary>
    /// Orchestrates step-up: if required, runs the challenge; failed challenge never reaches provider.
    /// </summary>
    /// <param name="identityProvider">The identity provider.</param>
    /// <param name="userRef">The user reference.</param>
    /// <param name="amountMinor">The amount in minor units.</param>
    /// <param name="isSensitiveOperation">Whether the operation is sensitive.</param>
    /// <param name="currency">Optional ISO 4217 currency code for threshold conversion.</param>
    /// <param name="cancellationToken">Cancellation token.</param>
    public static async Task<AuthResult> OrchestrateStepUpAsync(
        IIdentityProvider identityProvider,
        string userRef,
        long amountMinor,
        bool isSensitiveOperation,
        string? currency = null,
        CancellationToken cancellationToken = default)
    {
        if (!RequiresStepUp(amountMinor, isSensitiveOperation, currency))
            return new AuthResult(true, "none", null, null);

        var result = await identityProvider.StepUpAsync(userRef, "stepup-" + Guid.NewGuid().ToString("N"), cancellationToken).ConfigureAwait(false);
        // Failed challenge: result.Success == false; caller must not proceed to provider.
        return result;
    }
}
