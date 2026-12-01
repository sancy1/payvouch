package dev.payvouch.testing;

/** A webhook delivery as the provider would send it. */
public record FakeWebhook(String eventId, String type, String payload, int sequence) { }
