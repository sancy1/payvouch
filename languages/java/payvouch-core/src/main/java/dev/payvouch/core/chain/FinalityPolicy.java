package dev.payvouch.core.chain;

/** A finality policy. */
public record FinalityPolicy(String chain, int confirmationsRequired, boolean reorgPossible) { }
