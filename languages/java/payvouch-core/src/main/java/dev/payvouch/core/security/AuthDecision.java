package dev.payvouch.core.security;

/** An authorization decision. */
public record AuthDecision(boolean allowed, String reason) { }
