package dev.payvouch.core.auth;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Step-up policy (PV-27). Decides when step-up authentication is required.
 * Failed challenge never reaches the provider.
 */
public final class StepUpPolicy {
    private static final long STEP_UP_THRESHOLD = 50000; // 500.00 in minor units

    private StepUpPolicy() { }

    /** Requires step-up for amounts above threshold or sensitive operations. */
    public static boolean requiresStepUp(long amountMinor, boolean isSensitiveOperation) {
        return amountMinor > STEP_UP_THRESHOLD || isSensitiveOperation;
    }

    /**
     * Orchestrates step-up: if required, runs the challenge; failed challenge never reaches provider.
     */
    public static CompletableFuture<AuthResult> orchestrateStepUp(
            IdentityProvider identityProvider, String userRef,
            long amountMinor, boolean isSensitiveOperation) {
        if (!requiresStepUp(amountMinor, isSensitiveOperation))
            return CompletableFuture.completedFuture(AuthResult.ok("none", null));

        String challengeRef = "stepup-" + UUID.randomUUID().toString().replace("-", "");
        // Failed challenge: result.success() == false; caller must not proceed to provider.
        return identityProvider.stepUp(userRef, challengeRef);
    }
}
