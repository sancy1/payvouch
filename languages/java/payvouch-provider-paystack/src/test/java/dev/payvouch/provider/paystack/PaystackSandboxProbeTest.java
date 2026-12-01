package dev.payvouch.provider.paystack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.money.Money;
import dev.payvouch.core.providers.InitiateRequest;
import dev.payvouch.testing.PaystackTerminalSimulator;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * LIVE Paystack sandbox probes. Opt-in only: requires PAYVOUCH_PAYSTACK_LIVE=1 and
 * PAYSTACK_SECRET_KEY (+ optional PAYSTACK_PUBLIC_KEY, PAYSTACK_PAYER_EMAIL).
 * Never runs in CI. Used to verify real provider behaviour for the profile.
 */
class PaystackSandboxProbeTest {
    private static final List<String> KNOWN_STATUSES = List.of("unknown", "accepted", "rejected");
    private static final List<String> VERIFY_STATUSES = List.of("not_found", "unknown");

    private static boolean enabled() {
        return "1".equals(System.getenv("PAYVOUCH_PAYSTACK_LIVE"))
                && System.getenv("PAYSTACK_SECRET_KEY") != null
                && !System.getenv("PAYSTACK_SECRET_KEY").isEmpty();
    }

    private static PaystackAdapter adapter() {
        return new PaystackAdapter(PaystackOptions.fromEnvironment());
    }

    @Test
    void probeInitializeAndVerify() {
        if (!enabled()) return; // opt-in only

        PaystackAdapter adapter = adapter();
        String reference = "pvprobe-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        InitiateRequest request = new InitiateRequest(reference, Money.of(10000, "NGN"),
                "payer", "payee", "sandbox-probe", List.of("card"), null);

        var init = adapter.initiate(request).join();
        System.out.println("initiate: accepted=" + init.accepted() + " ref=" + init.providerRef()
                + " nextAction=" + (init.nextAction() != null ? init.nextAction().url() : null)
                + " error=" + (init.error() != null ? init.error().kind() + ":" + init.error().message() : null));
        assertTrue(init.accepted(), "initialize failed: " + (init.error() != null ? init.error().message() : null));
        assertNotNull(init.nextAction());

        // Verify immediately: should be pending/unknown (not yet paid).
        var status = adapter.queryStatus(reference).join();
        System.out.println("verify(initial): status=" + status.status() + " amount=" + status.amountMinor()
                + " " + status.currency()
                + " error=" + (status.error() != null ? status.error().kind() : null));
        assertTrue(KNOWN_STATUSES.contains(status.status()));
    }

    @Test
    void probeVerifyUnknownReference() {
        if (!enabled()) return;

        PaystackAdapter adapter = adapter();
        var status = adapter.queryStatus("pvprobe-nonexistent-"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 8)).join();
        System.out.println("verify(missing): status=" + status.status()
                + " error=" + (status.error() != null ? status.error().kind() + ":" + status.error().providerCode() : null));
        // Documents real not-found behaviour for the profile.
        assertTrue(VERIFY_STATUSES.contains(status.status()));
    }

    @Test
    void probeWebhookSignatureRoundtrip() throws Exception {
        if (!enabled()) return;

        PaystackAdapter adapter = adapter();
        String secret = System.getenv("PAYSTACK_SECRET_KEY");
        String body = "{\"event\":\"charge.success\",\"data\":{\"reference\":\"pvprobe-test\"}}";
        Mac mac = Mac.getInstance("HmacSHA512");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
        String signature = HexFormat.of().formatHex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)))
                .toLowerCase(java.util.Locale.ROOT);

        var result = adapter.verifyWebhook(body.getBytes(StandardCharsets.UTF_8),
                Map.of("x-paystack-signature", signature)).join();
        assertTrue(result.verified());
        assertEquals("charge.success", result.eventType());

        var bad = adapter.verifyWebhook(body.getBytes(StandardCharsets.UTF_8),
                Map.of("x-paystack-signature", "bad")).join();
        assertFalse(bad.verified());
    }
}
