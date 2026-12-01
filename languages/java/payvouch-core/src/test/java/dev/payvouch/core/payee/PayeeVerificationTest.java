package dev.payvouch.core.payee;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** T-P4.2-S3-U/I/S: payee verification (ported from dotnet PayeeVerificationTests). */
class PayeeVerificationTest {

    private static final class FakeNameEnquiry implements NameEnquiryAdapter {
        boolean available = true;
        String accountName = "John Doe";

        @Override
        public CompletableFuture<NameEnquiryResult> enquire(String accountNumber, String bankCode) {
            return CompletableFuture.completedFuture(new NameEnquiryResult(accountName, available));
        }
    }

    @Test
    void resultMapping() {
        FakeNameEnquiry adapter = new FakeNameEnquiry();
        adapter.accountName = "John Doe";
        PayeeVerification result = PayeeVerifier.verify(adapter, "123", null, "John Doe").join();
        assertEquals(PayeeVerificationKind.MATCH, result.kind());

        adapter.accountName = "Jane Smith";
        PayeeVerification mismatch = PayeeVerifier.verify(adapter, "123", null, "John Doe").join();
        assertEquals(PayeeVerificationKind.NO_MATCH, mismatch.kind());
    }

    @Test
    void adapterUnavailable() {
        FakeNameEnquiry adapter = new FakeNameEnquiry();
        adapter.available = false;
        PayeeVerification result = PayeeVerifier.verify(adapter, "123", null, "John Doe").join();
        assertEquals(PayeeVerificationKind.UNAVAILABLE, result.kind());
        assertNotEquals(PayeeVerificationKind.MATCH, result.kind());
    }

    @Test
    void coolingPeriodForChangedDetails() {
        Instant lastChange = Instant.now().minus(Duration.ofHours(1));
        Instant now = Instant.now();
        assertFalse(PayeeVerifier.canChangePayee(lastChange, now, Duration.ofHours(24)));
        assertTrue(PayeeVerifier.canChangePayee(lastChange.minus(Duration.ofHours(24)), now, Duration.ofHours(24)));
    }

    @Test
    void verifyATestPayeeSmoke() {
        FakeNameEnquiry adapter = new FakeNameEnquiry();
        adapter.accountName = "John Doe";
        PayeeVerification result = PayeeVerifier.verify(adapter, "123", null, "John Doe").join();
        assertEquals(PayeeVerificationKind.MATCH, result.kind());
    }
}
