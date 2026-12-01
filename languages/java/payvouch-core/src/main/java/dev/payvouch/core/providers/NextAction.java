package dev.payvouch.core.providers;

import java.time.Instant;

/** A typed 'next action' for the customer (minimum PV-24 slice: redirect with expiry). */
public record NextAction(String kind, String url, Instant expiresAt) { }
