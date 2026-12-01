package dev.payvouch.core.methods;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/** T-P3.4-S3-U/I/S: payment method families (ported from dotnet PaymentMethodTests). */
class PaymentMethodTest {

    @Test
    void typedRequestTests() {
        assertNotNull(MethodFamilyValidator.validate(new PaymentMethodRequest(PaymentMethodFamily.CARD)));
        assertNull(MethodFamilyValidator.validate(
                new PaymentMethodRequest(PaymentMethodFamily.CARD, "tok_123", null, null)));

        assertNotNull(MethodFamilyValidator.validate(new PaymentMethodRequest(PaymentMethodFamily.BANK_TRANSFER)));
        assertNull(MethodFamilyValidator.validate(
                new PaymentMethodRequest(PaymentMethodFamily.BANK_TRANSFER, null, "0123456789", null)));

        assertNotNull(MethodFamilyValidator.validate(new PaymentMethodRequest(PaymentMethodFamily.USSD)));
        assertNull(MethodFamilyValidator.validate(
                new PaymentMethodRequest(PaymentMethodFamily.USSD, null, null, "mtn")));
    }

    @Test
    void allFamiliesValidate() {
        for (PaymentMethodFamily family : PaymentMethodFamily.values()) {
            PaymentMethodRequest valid = switch (family) {
                case CARD -> new PaymentMethodRequest(family, "tok", null, null);
                case BANK_TRANSFER -> new PaymentMethodRequest(family, null, "123", null);
                case USSD -> new PaymentMethodRequest(family, null, null, "mtn");
                case WALLET -> new PaymentMethodRequest(family, "wal", null, null);
                case BANK_REDIRECT -> new PaymentMethodRequest(family, "bank", null, null);
                case MOBILE_MONEY -> new PaymentMethodRequest(family, "momo", null, null);
                case DIRECT_DEBIT -> new PaymentMethodRequest(family, null, "123", null);
                case INSTANT_RAIL -> new PaymentMethodRequest(family, "rail", null, null);
                case QR -> new PaymentMethodRequest(family, "qr", null, null);
                case VOUCHER -> new PaymentMethodRequest(family, "vch", null, null);
            };
            assertNull(MethodFamilyValidator.validate(valid), family.name());
        }
    }

    @Test
    void delayedAbandonedWrongAmountReturnedPaths() {
        assertEquals(PathOutcome.DELAYED,
                MethodPathHandler.classify(PaymentMethodFamily.BANK_TRANSFER, "pending", 10000L, 10000L));
        assertEquals(PathOutcome.ABANDONED,
                MethodPathHandler.classify(PaymentMethodFamily.BANK_TRANSFER, "expired", 10000L, 10000L));
        assertEquals(PathOutcome.WRONG_AMOUNT,
                MethodPathHandler.classify(PaymentMethodFamily.BANK_TRANSFER, "accepted", 10000L, 9999L));
        assertEquals(PathOutcome.RETURNED,
                MethodPathHandler.classify(PaymentMethodFamily.BANK_TRANSFER, "returned", 10000L, 10000L));
        assertEquals(PathOutcome.SUCCEEDED,
                MethodPathHandler.classify(PaymentMethodFamily.CARD, "accepted", 10000L, 10000L));
    }

    @Test
    void eachShippedFamilyPassesFourPathTests() {
        PaymentMethodFamily[] shipped = {
                PaymentMethodFamily.CARD, PaymentMethodFamily.BANK_TRANSFER, PaymentMethodFamily.USSD};
        for (PaymentMethodFamily family : shipped) {
            assertEquals(PathOutcome.DELAYED,
                    MethodPathHandler.classify(family, "pending", 10000L, 10000L));
            assertEquals(PathOutcome.ABANDONED,
                    MethodPathHandler.classify(family, "expired", 10000L, 10000L));
            assertEquals(PathOutcome.WRONG_AMOUNT,
                    MethodPathHandler.classify(family, "accepted", 10000L, 9999L));
            assertEquals(PathOutcome.RETURNED,
                    MethodPathHandler.classify(family, "returned", 10000L, 10000L));
        }
    }

    @Test
    void oneTransferSmoke() {
        PaymentMethodRequest request = new PaymentMethodRequest(
                PaymentMethodFamily.BANK_TRANSFER, null, "0123456789", null);
        assertNull(MethodFamilyValidator.validate(request));
        PathOutcome outcome = MethodPathHandler.classify(
                PaymentMethodFamily.BANK_TRANSFER, "accepted", 10000L, 10000L);
        assertEquals(PathOutcome.SUCCEEDED, outcome);
    }
}
