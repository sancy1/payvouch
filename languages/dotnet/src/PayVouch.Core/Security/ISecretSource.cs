namespace PayVouch.Core.Security;

/// <summary>Source of secrets (environment, vault, secret manager). Implementations must not log values.</summary>
public interface ISecretSource
{
    /// <summary>Returns the current value of the named secret. Called on every use unless cached by the caller.</summary>
    Task<SecretString> GetAsync(string name, CancellationToken cancellationToken = default);
}
