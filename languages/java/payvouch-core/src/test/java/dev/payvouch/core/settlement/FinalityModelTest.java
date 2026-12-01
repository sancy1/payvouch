package dev.payvouch.core.settlement;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** T-P4.1-S2-U/I/S: settlement and finality model (ported from dotnet FinalityModelTests). */
class FinalityModelTest {

    private static FinalityProfile profile() {
        return profile(true, true);
    }

    private static FinalityProfile profile(boolean canReverse, boolean verified) {
        return new FinalityProfile("fake", canReverse, Duration.ofHours(24), verified,
                Instant.now().minus(Duration.ofDays(1)));
    }

    @Test
    void queryRules() {
        FinalityProfile profile = profile();
        assertTrue(FinalityModel.mayRelease(profile, SettlementStage.SETTLED, 10000, 50000));
        assertFalse(FinalityModel.mayRelease(profile, SettlementStage.CLEARING, 10000, 50000));
        assertFalse(FinalityModel.mayRelease(profile, SettlementStage.SETTLED, 60000, 50000));
        assertFalse(FinalityModel.mayRelease(profile(false, false), SettlementStage.SETTLED, 10000, 50000));
    }

    @Test
    void reversalAfterSuccess() {
        FinalityProfile profile = profile(true, true);
        Instant settledAt = Instant.now().minus(Duration.ofHours(1));
        Instant now = Instant.now();
        assertTrue(FinalityModel.canReverse(profile, SettlementStage.SETTLED, settledAt, now));
        assertFalse(FinalityModel.canReverse(profile, SettlementStage.SETTLED,
                settledAt.minus(Duration.ofHours(25)), now));
        assertFalse(FinalityModel.canReverse(profile, SettlementStage.CLEARING, settledAt, now));
    }

    @Test
    void mayIReleaseQuerySmoke() {
        FinalityProfile profile = profile();
        assertTrue(FinalityModel.mayRelease(profile, SettlementStage.SETTLED, 10000, 50000));
    }
}
