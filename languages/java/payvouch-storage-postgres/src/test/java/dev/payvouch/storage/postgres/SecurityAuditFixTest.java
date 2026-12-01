package dev.payvouch.storage.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.intents.PaymentIntent;
import dev.payvouch.core.money.Money;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Security audit 2026-11-29 fixes: F2 amount validation. */
class SecurityAuditFixTest {

    private static final List<String> METHODS = List.of("card");

    @Test
    void intentRejectsNonPositiveAmount() {
        for (long minorUnits : new long[]{0, -1, -5000}) {
            assertThrows(IllegalArgumentException.class, () -> PaymentIntent.create(
                    UUID.randomUUID(), Money.of(minorUnits, "NGN"), "payer", "payee", "test",
                    METHODS, null, null, java.util.Map.of()));
        }
    }

    @Test
    void intentAcceptsPositiveAmount() {
        PaymentIntent intent = PaymentIntent.create(
                UUID.randomUUID(), Money.of(100, "NGN"), "payer", "payee", "test",
                METHODS, null, null, java.util.Map.of());
        assertEquals(100, intent.amount().minorUnits());
    }
}
