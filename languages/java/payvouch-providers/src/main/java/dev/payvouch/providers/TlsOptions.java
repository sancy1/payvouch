package dev.payvouch.providers;

/** TLS options for provider transport. mTLS is opt-in. */
public record TlsOptions(
        boolean requireClientCertificate,
        boolean validateServerCertificate,
        String environment) {

    public TlsOptions {
        if (environment == null) environment = "Development";
    }

    public TlsOptions(boolean requireClientCertificate, boolean validateServerCertificate) {
        this(requireClientCertificate, validateServerCertificate, "Development");
    }

    /** Certificate validation cannot be disabled in production. */
    public void validate() {
        if ("Production".equals(environment) && !validateServerCertificate)
            throw new IllegalStateException("certificate validation cannot be disabled in production");
    }
}
