namespace PayVouch.Providers;

/// <summary>TLS options for provider transport. mTLS is opt-in.</summary>
public sealed record TlsOptions
{
    public bool RequireClientCertificate { get; init; }
    public bool ValidateServerCertificate { get; init; } = true;
    public string Environment { get; init; } = "Development";

    /// <summary>Certificate validation cannot be disabled in production.</summary>
    public void Validate()
    {
        if (Environment == "Production" && !ValidateServerCertificate)
            throw new InvalidOperationException("certificate validation cannot be disabled in production");
    }
}
