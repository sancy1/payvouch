package dev.payvouch.core.security;

/** A signed PayVouch message with nonce and timestamp. */
public record SignedMessage(
        String nonce,
        long timestampUnixMs,
        String payloadJson,
        String signature) { }
