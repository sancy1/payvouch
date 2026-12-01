package dev.payvouch.core.providers;

public record WebhookVerification(boolean verified, String eventType, ProviderError error) {

    public static WebhookVerification ok(String eventType) {
        return new WebhookVerification(true, eventType, null);
    }

    public static WebhookVerification fail(ProviderError error) {
        return new WebhookVerification(false, null, error);
    }
}
