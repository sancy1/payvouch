package dev.payvouch.core.screening;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;

/** T-P4.2-S4-U/I/S: screening, KYC and monitoring adapters (ported from dotnet ScreeningServiceTests). */
class ScreeningServiceTest {

    private static final class FakeScreeningAdapter implements ScreeningAdapter {
        boolean outage;
        String status = "CLEAR";

        @Override
        public CompletableFuture<ScreeningResult> screen(String partyRef) {
            if (outage)
                return CompletableFuture.failedFuture(
                        new IllegalStateException("screening provider unavailable"));
            return CompletableFuture.completedFuture(
                    new ScreeningResult(partyRef, status, "list-v1", Instant.now()));
        }
    }

    @Test
    void holdRules() {
        FakeScreeningAdapter adapter = new FakeScreeningAdapter();
        adapter.status = "HOLD";
        ScreeningService service = new ScreeningService(adapter);
        ScreeningResult result = service.screen("party-1").join();
        assertEquals("HOLD", result.status());
        assertEquals(1, service.reviewQueue().size());
        assertFalse(ScreeningService.canProceed("party-1", result));
    }

    @Test
    void providerOutage() {
        FakeScreeningAdapter adapter = new FakeScreeningAdapter();
        adapter.outage = true;
        ScreeningService service = new ScreeningService(adapter);
        assertThrows(java.util.concurrent.CompletionException.class,
                () -> service.screen("party-1").join());
    }

    @Test
    void screenATestPartySmoke() {
        FakeScreeningAdapter adapter = new FakeScreeningAdapter();
        adapter.status = "CLEAR";
        ScreeningService service = new ScreeningService(adapter);
        ScreeningResult result = service.screen("party-1").join();
        assertEquals("CLEAR", result.status());
        assertTrue(ScreeningService.canProceed("party-1", result));
    }

    @Test
    void noOutboundWhilePending() {
        FakeScreeningAdapter adapter = new FakeScreeningAdapter();
        adapter.status = "REVIEW";
        ScreeningService service = new ScreeningService(adapter);
        ScreeningResult result = service.screen("party-1").join();
        assertFalse(ScreeningService.canProceed("party-1", result)); // pending check blocks
    }
}
