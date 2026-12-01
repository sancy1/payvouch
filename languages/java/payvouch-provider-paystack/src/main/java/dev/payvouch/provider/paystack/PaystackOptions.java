package dev.payvouch.provider.paystack;

import java.time.Duration;

/**
 * Paystack adapter configuration. Secrets come from environment variables or
 * user-secrets only — never from code, files or tests.
 */
public record PaystackOptions(
        String secretKey,
        String publicKey,
        String baseUrl,
        String callbackUrl,
        String payerEmailFallback,
        Duration timeout) {

    public PaystackOptions {
        if (secretKey == null || secretKey.isEmpty())
            throw new IllegalArgumentException("secretKey is required");
        if (baseUrl == null) baseUrl = "https://api.paystack.co";
        if (callbackUrl == null) callbackUrl = "http://localhost:3000/payment-success";
        if (timeout == null) timeout = Duration.ofSeconds(30);
    }

    /** Loads options from environment variables. Throws if the secret key is missing. */
    public static PaystackOptions fromEnvironment() {
        String secret = System.getenv("PAYSTACK_SECRET_KEY");
        if (secret == null || secret.isEmpty())
            throw new IllegalStateException("PAYSTACK_SECRET_KEY environment variable is not set.");
        return new PaystackOptions(
                secret,
                System.getenv("PAYSTACK_PUBLIC_KEY"),
                System.getenv("PAYSTACK_BASE_URL") != null ? System.getenv("PAYSTACK_BASE_URL") : "https://api.paystack.co",
                System.getenv("PAYSTACK_CALLBACK_URL") != null ? System.getenv("PAYSTACK_CALLBACK_URL") : "http://localhost:3000/payment-success",
                System.getenv("PAYSTACK_PAYER_EMAIL"),
                null);
    }
}
