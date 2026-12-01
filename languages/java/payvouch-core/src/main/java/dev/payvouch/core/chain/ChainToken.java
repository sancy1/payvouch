package dev.payvouch.core.chain;

/** A chain and token allow-list entry. */
public record ChainToken(String chain, String asset, boolean allowed) { }
