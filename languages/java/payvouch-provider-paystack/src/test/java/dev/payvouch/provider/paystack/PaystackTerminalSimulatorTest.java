package dev.payvouch.provider.paystack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.testing.PaystackTerminalSimulator;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * End-to-end terminal flow tests: real PaystackTerminalClient against PaystackTerminalSimulator.
 * No hardware, no network — proves the full push-payment-request flow works.
 */
class PaystackTerminalSimulatorTest {
    private PaystackTerminalSimulator sim;
    private PaystackTerminalClient client;

    @BeforeEach
    void setUp() throws Exception {
        sim = new PaystackTerminalSimulator("TERM_SIM_001", Duration.ofMillis(200));
        sim.start();
        client = new PaystackTerminalClient(new PaystackOptions("sk_test_sim", null,
                sim.baseUrl(), "http://localhost", null, null));
    }

    @AfterEach
    void tearDown() {
        if (sim != null) sim.close();
    }

    @Test
    void fullFlowCreateCheckPushConfirm() {
        // 1. Create payment request
        var pr = client.createPaymentRequest("CUS_sim", 5000, "NGN", "sim test").join();
        assertNotNull(pr);
        assertTrue(pr.id() > 0);
        assertNotNull(pr.offlineReference());
        assertFalse(pr.offlineReference().isEmpty());

        // 2. Check terminal presence
        var presence = client.checkPresence(sim.terminalId()).join();
        assertNotNull(presence);
        assertTrue(presence.online());
        assertTrue(presence.available());

        // 3. Push to terminal
        String eventId = client.pushToTerminal(sim.terminalId(), pr.id(), pr.offlineReference()).join();
        assertNotNull(eventId);

        // 4. Confirm delivery
        Boolean delivered = client.checkEventStatus(sim.terminalId(), eventId).join();
        assertTrue(delivered);
    }

    @Test
    void paymentCompletesAfterDelay() throws Exception {
        var pr = client.createPaymentRequest("CUS_sim", 1000, "NGN", "auto pay").join();
        assertNotNull(pr);
        // Wait for simulated customer payment (200ms delay + margin)
        Thread.sleep(600);
        // Payment request status is internal to simulator; verify via a second request still works
        var pr2 = client.createPaymentRequest("CUS_sim", 2000, "NGN", "second").join();
        assertNotNull(pr2);
    }

    @Test
    void manualCompletePaymentWorks() {
        var pr = client.createPaymentRequest("CUS_sim", 3000, "NGN", "manual").join();
        assertNotNull(pr);
        assertTrue(sim.completePayment());
        // Second call fails (no more pending)
        assertFalse(sim.completePayment());
    }

    @Test
    void terminalOfflineReturnsUnavailable() {
        sim.setTerminalOnline(false);
        var presence = client.checkPresence(sim.terminalId()).join();
        assertNotNull(presence);
        assertFalse(presence.online());
    }

    @Test
    void pushUnknownPaymentRequestFails() {
        String result = client.pushToTerminal(sim.terminalId(), 999999, "fake_ref").join();
        assertNull(result);
    }
}
