package dev.payvouch.core.providers;

import dev.payvouch.core.money.Money;
import java.time.Instant;
import java.util.List;

/** One logical initiate request to a provider. No provider types in the core. */
public record InitiateRequest(
        String providerRequestRef,
        Money amount,
        String payerRef,
        String payeeRef,
        String purpose,
        List<String> methods,
        Instant expiresAt) { }
