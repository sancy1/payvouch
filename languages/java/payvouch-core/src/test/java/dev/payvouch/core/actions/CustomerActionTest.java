package dev.payvouch.core.actions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** T-P3.4-S2-U/I/S: customer-action orchestration (ported from dotnet CustomerActionTests). */
class CustomerActionTest {

    @Test
    void actionTypesWithExpiryAndResumption() {
        CustomerAction action = ActionOrchestrator.createAction(
                ActionKind.REDIRECT, "https://pay.example.com/pay", "op-1", Duration.ofMinutes(10));
        assertEquals(ActionKind.REDIRECT, action.kind());
        assertTrue(action.expiresAt().isAfter(Instant.now()));
        assertNotNull(action.resumptionCode());
        assertFalse(action.resumptionCode().isEmpty());
    }

    @Test
    void expiryTests() {
        CustomerAction action = ActionOrchestrator.createAction(
                ActionKind.REDIRECT, "https://pay.example.com/pay", "op-1", Duration.ofSeconds(1));
        Instant now = Instant.now().plusSeconds(2);
        assertTrue(ActionOrchestrator.isExpired(action, now));
        assertFalse(ActionOrchestrator.validateReturn(action, action.resumptionCode(), now));
    }

    @Test
    void forgedReturnRejected() {
        CustomerAction action = ActionOrchestrator.createAction(
                ActionKind.REDIRECT, "https://pay.example.com/pay", "op-1", Duration.ofMinutes(10));
        Instant now = Instant.now();
        assertFalse(ActionOrchestrator.validateReturn(action, "wrong-token", now));
        assertTrue(ActionOrchestrator.validateReturn(action, action.resumptionCode(), now));
    }

    @Test
    void abandonmentExpires() {
        CustomerAction action = ActionOrchestrator.createAction(
                ActionKind.OTP, "https://pay.example.com/otp", "op-1", Duration.ofMinutes(5));
        Instant now = Instant.now().plus(Duration.ofMinutes(6));
        assertTrue(ActionOrchestrator.isExpired(action, now));
        assertFalse(ActionOrchestrator.validateReturn(action, action.resumptionCode(), now));
    }

    @Test
    void openRedirectChecks() {
        assertThrows(IllegalArgumentException.class, () -> ActionOrchestrator.createAction(
                ActionKind.REDIRECT, "http://insecure.com", "op-1", Duration.ofMinutes(1)));
        assertThrows(IllegalArgumentException.class, () -> ActionOrchestrator.createAction(
                ActionKind.REDIRECT, "javascript:alert(1)", "op-1", Duration.ofMinutes(1)));
        assertThrows(IllegalArgumentException.class, () -> ActionOrchestrator.createAction(
                ActionKind.REDIRECT, "//evil.com", "op-1", Duration.ofMinutes(1)));
        assertThrows(IllegalArgumentException.class, () -> ActionOrchestrator.createAction(
                ActionKind.REDIRECT, "data:text/html,<script>", "op-1", Duration.ofMinutes(1)));
        CustomerAction action = ActionOrchestrator.createAction(
                ActionKind.REDIRECT, "https://pay.example.com/pay", "op-1", Duration.ofMinutes(1));
        assertEquals("https://pay.example.com/pay", action.url());
    }

    @Test
    void threeDSecureIsProviderRun() {
        CustomerAction action = ActionOrchestrator.createAction(
                ActionKind.THREE_D_SECURE, "https://provider.example.com/3ds", "op-1", Duration.ofMinutes(5));
        assertEquals(ActionKind.THREE_D_SECURE, action.kind());
        assertTrue(action.url().contains("provider"));
    }

    @Test
    void redirectAndReturnSmoke() {
        CustomerAction action = ActionOrchestrator.createAction(
                ActionKind.REDIRECT, "https://pay.example.com/pay", "op-1", Duration.ofMinutes(10));
        Instant now = Instant.now();
        assertTrue(ActionOrchestrator.validateReturn(action, action.resumptionCode(), now));
    }
}
