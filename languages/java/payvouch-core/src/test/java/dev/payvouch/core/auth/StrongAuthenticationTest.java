package dev.payvouch.core.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** T-P3.5-S2-U/I/S: strong authentication orchestration (ported from dotnet StrongAuthenticationTests). */
class StrongAuthenticationTest {

    private static final class FakeIdentityProvider implements IdentityProvider {
        boolean stepUpSucceeds = true;

        @Override
        public CompletableFuture<AuthResult> authenticate(String userRef) {
            return CompletableFuture.completedFuture(AuthResult.ok("password", "ev-1"));
        }

        @Override
        public CompletableFuture<AuthResult> stepUp(String userRef, String challengeRef) {
            return CompletableFuture.completedFuture(stepUpSucceeds
                    ? AuthResult.ok("webauthn", "ev-stepup")
                    : AuthResult.fail("webauthn", "challenge failed"));
        }
    }

    @Test
    void policyTests() {
        assertFalse(StepUpPolicy.requiresStepUp(10000, false));
        assertTrue(StepUpPolicy.requiresStepUp(60000, false)); // above threshold
        assertTrue(StepUpPolicy.requiresStepUp(10000, true)); // sensitive
    }

    @Test
    void failedChallengeNeverReachesProvider() {
        FakeIdentityProvider provider = new FakeIdentityProvider();
        provider.stepUpSucceeds = false;
        AuthResult result = StepUpPolicy.orchestrateStepUp(provider, "user-1", 60000, false).join();
        assertFalse(result.success());
        assertEquals("challenge failed", result.failureReason());
    }

    @Test
    void stepUpOnceSmoke() {
        FakeIdentityProvider provider = new FakeIdentityProvider();
        provider.stepUpSucceeds = true;
        AuthResult result = StepUpPolicy.orchestrateStepUp(provider, "user-1", 60000, false).join();
        assertTrue(result.success());
        assertEquals("webauthn", result.method());
    }

    @Test
    void noStepUpForSmallAmount() {
        FakeIdentityProvider provider = new FakeIdentityProvider();
        AuthResult result = StepUpPolicy.orchestrateStepUp(provider, "user-1", 10000, false).join();
        assertTrue(result.success());
        assertEquals("none", result.method());
    }
}
