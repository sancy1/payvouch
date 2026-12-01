package dev.payvouch.storage.postgres;

/** Result of receiving a webhook. */
public record WebhookReceipt(WebhookReceiptKind kind, String reason, String eventId) {

    public static WebhookReceipt stored(String eventId) {
        return new WebhookReceipt(WebhookReceiptKind.Stored, null, eventId);
    }

    public static WebhookReceipt duplicate(String eventId) {
        return new WebhookReceipt(WebhookReceiptKind.Duplicate, null, eventId);
    }

    public static WebhookReceipt rejected(String reason) {
        return new WebhookReceipt(WebhookReceiptKind.Rejected, reason, null);
    }
}
