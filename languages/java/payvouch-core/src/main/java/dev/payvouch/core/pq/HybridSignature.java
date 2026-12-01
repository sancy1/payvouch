package dev.payvouch.core.pq;

/** Hybrid signature: classical + post-quantum. */
public record HybridSignature(String classicalSignature, String pqSignature, String algorithm) { }
