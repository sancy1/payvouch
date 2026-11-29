package dev.payvouch.core.ports;

import java.net.URI;

/** DRAFT contract. Confirm in sprint P0.4-S2 before building on it. Fields other than kind may be null. */
public record ProviderResult(ProviderResultKind kind, String providerReference, URI actionUrl, String reason) { }
