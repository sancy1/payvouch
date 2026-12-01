package dev.payvouch.core.screening;

import java.util.concurrent.CompletableFuture;

/** Screening adapter interface. */
public interface ScreeningAdapter {
    CompletableFuture<ScreeningResult> screen(String partyRef);
}
