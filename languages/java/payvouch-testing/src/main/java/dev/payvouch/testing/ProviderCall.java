package dev.payvouch.testing;

import java.time.Instant;

/** One recorded provider call. */
public record ProviderCall(String reference, String payloadHash, Instant at) { }
