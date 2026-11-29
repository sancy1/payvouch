namespace PayVouch.Core.Security;

/// <summary>
/// Refuses to start when a live provider key is used in a development environment.
/// </summary>
public static class SecretGuard
{
    private static readonly string[] LivePrefixes = ["sk_live_", "FLWSECK_LIVE-", "FLWPUBK_LIVE-"];

    /// <param name="environment">The host environment name (e.g. "Development", "Production").</param>
    /// <param name="secret">The secret to check.</param>
    /// <param name="secretName">Name used in the error message (never the value).</param>
    public static void EnsureNotLiveInDevelopment(string environment, SecretString secret, string secretName)
    {
        if (!string.Equals(environment, "Development", StringComparison.OrdinalIgnoreCase)) return;
        var value = secret.Reveal();
        foreach (var prefix in LivePrefixes)
            if (value.StartsWith(prefix, StringComparison.Ordinal))
                throw new InvalidOperationException(
                    $"Secret '{secretName}' looks like a LIVE provider key but the environment is Development. Refusing to start.");
    }
}
