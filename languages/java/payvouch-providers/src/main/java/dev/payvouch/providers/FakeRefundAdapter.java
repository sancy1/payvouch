package dev.payvouch.providers;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

/** Fake refund adapter for tests and the fake provider. */
public final class FakeRefundAdapter implements RefundAdapter {
    private volatile boolean timeout;
    private volatile boolean fail;
    private int callCount;

    public void setTimeout(boolean timeout) { this.timeout = timeout; }
    public void setFail(boolean fail) { this.fail = fail; }
    public int callCount() { return callCount; }

    @Override
    public CompletableFuture<RefundResult> refund(UUID refundId, UUID originalOperationId,
                                                  long amountMinor, String currency) {
        callCount++;
        if (timeout) return CompletableFuture.failedFuture(new TimeoutException("refund timeout"));
        if (fail) return CompletableFuture.completedFuture(new RefundResult(false, null, false));
        return CompletableFuture.completedFuture(
                new RefundResult(true, "fake-refund-" + refundId.toString().replace("-", ""), false));
    }
}
