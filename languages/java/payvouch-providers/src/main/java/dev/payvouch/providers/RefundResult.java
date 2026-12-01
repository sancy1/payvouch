package dev.payvouch.providers;

/** Result of a provider refund call. Unknown = timeout/unclear, never failure. */
public record RefundResult(boolean success, String providerRef, boolean unknown) { }
