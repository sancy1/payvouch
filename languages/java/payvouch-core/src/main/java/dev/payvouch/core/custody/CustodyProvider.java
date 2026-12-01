package dev.payvouch.core.custody;

import java.util.concurrent.CompletableFuture;

/** Custody provider interface. */
public interface CustodyProvider {
    CompletableFuture<SigningResponse> sign(SigningRequest request);
}
