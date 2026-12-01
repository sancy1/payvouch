package dev.payvouch.core.security;

/** Content Security Policy builder. */
public final class ContentSecurityPolicy {
    private ContentSecurityPolicy() { }

    /** Builds a strict CSP for payment pages. */
    public static String build(String scriptSrc, String connectSrc) {
        return "default-src 'self'; script-src " + scriptSrc + "; connect-src " + connectSrc
                + "; img-src 'self' data:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'";
    }

    public static String build() {
        return build("'self'", "'self'");
    }
}
