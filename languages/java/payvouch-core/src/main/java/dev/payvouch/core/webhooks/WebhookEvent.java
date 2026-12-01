package dev.payvouch.core.webhooks;

/** The minimal fields extracted from a verified webhook body. */
public record WebhookEvent(String eventId, String providerRequestRef, String providerRef, String eventType) { }
