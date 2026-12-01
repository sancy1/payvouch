package dev.payvouch.providers;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Provider refund adapter contract. Implementations are per provider, after profile verification. */
public interface RefundAdapter {
    CompletableFuture<RefundResult> refund(UUID refundId, UUID originalOperationId,
                                           long amountMinor, String currency);
}
