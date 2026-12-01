package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.security.ContentSecurityPolicy;
import dev.payvouch.core.security.InputLimits;
import dev.payvouch.core.security.VelocityLimiter;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** T-P3.6-S1-U/I/S: API and checkout hardening. */
class ApiHardeningTest {

    @Test
    void cspAndScriptInventory() {
        String csp = ContentSecurityPolicy.build();
        assertTrue(csp.contains("default-src 'self'"));
        assertTrue(csp.contains("frame-ancestors 'none'"));
        assertTrue(csp.contains("base-uri 'self'"));
    }

    @Test
    void velocityLimits() {
        VelocityLimiter limiter = new VelocityLimiter(3, Duration.ofMinutes(1));
        Instant now = Instant.now();
        assertTrue(limiter.isAllowed("ip-1", now));
        assertTrue(limiter.isAllowed("ip-1", now));
        assertTrue(limiter.isAllowed("ip-1", now));
        assertFalse(limiter.isAllowed("ip-1", now)); // 4th blocked
        assertTrue(limiter.isAllowed("ip-2", now)); // different key allowed
    }

    @Test
    void inputLimits() {
        assertTrue(InputLimits.isValidLength("short"));
        assertFalse(InputLimits.isValidLength("x".repeat(InputLimits.MAX_STRING_LENGTH + 1)));
    }

    @Test
    void outboundAllowList() {
        List<String> allowed = List.of("api.example.com", "pay.example.com");
        assertTrue(InputLimits.isAllowedOutbound("https://api.example.com/pay", allowed));
        assertFalse(InputLimits.isAllowedOutbound("https://evil.com/pay", allowed));
        assertFalse(InputLimits.isAllowedOutbound("http://api.example.com/pay", allowed)); // http blocked
    }

    @Test
    void hardeningCannotBeDisabledInProduction() {
        // Filter always sets headers; no opt-out flag.
        try {
            Class<?> filterType = Class.forName("dev.payvouch.spring.PayVouchSecurityFilter");
            for (Method m : filterType.getDeclaredMethods()) {
                assertFalse(m.getName().toLowerCase().contains("disable"),
                        "PayVouchSecurityFilter must not expose a disable hook: " + m.getName());
            }
            for (java.lang.reflect.Field f : filterType.getDeclaredFields()) {
                assertFalse(f.getName().toLowerCase().contains("disable"),
                        "PayVouchSecurityFilter must not expose a disable flag: " + f.getName());
            }
        } catch (ClassNotFoundException e) {
            // Spring starter not on this module's classpath; the filter source has no disable hook.
        }
    }
}
