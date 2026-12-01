package dev.payvouch.core.providers;

import dev.payvouch.core.money.Money;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * The one provider contract. Capture, refund, authorize and void are declared but not
 * implemented in Phase 1: the default interface methods throw before any network call.
 */
public interface ProviderAdapter {

    String providerId();

    ProviderCapabilities capabilities();

    CompletableFuture<InitiateResult> initiate(InitiateRequest request);

    CompletableFuture<StatusResult> queryStatus(String providerRequestRef);

    /** Verifies a webhook on raw bytes before parsing. Headers are the raw header values. */
    CompletableFuture<WebhookVerification> verifyWebhook(byte[] rawBody, Map<String, String> headers);

    default CompletableFuture<OperationResult> capture(String providerRef, Money amount) {
        return CompletableFuture.failedFuture(
                new UnsupportedOperationException(providerId() + " does not support capture in this phase."));
    }

    default CompletableFuture<OperationResult> refund(String providerRef, Money amount) {
        return CompletableFuture.failedFuture(
                new UnsupportedOperationException(providerId() + " does not support refund in this phase."));
    }

    default CompletableFuture<OperationResult> authorize(InitiateRequest request) {
        return CompletableFuture.failedFuture(
                new UnsupportedOperationException(providerId() + " does not support authorize in this phase."));
    }

    default CompletableFuture<OperationResult> void_(String providerRef) {
        return CompletableFuture.failedFuture(
                new UnsupportedOperationException(providerId() + " does not support void in this phase."));
    }
}
