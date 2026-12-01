package dev.payvouch.core.webhooks;

import java.util.Map;

/** Verifies a webhook signature over the exact raw bytes, in constant time, before parsing. */
public interface WebhookSignatureVerifier {
    boolean verify(byte[] rawBody, Map<String, String> headers);
}
