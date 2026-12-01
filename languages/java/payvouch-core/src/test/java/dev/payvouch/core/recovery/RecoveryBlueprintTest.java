package dev.payvouch.core.recovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** T-P5.1-S1-I/S: deployment, database and recovery blueprints (ported from dotnet RecoveryBlueprintTests). */
class RecoveryBlueprintTest {

    @Test
    void restoreAndFailoverDrills() {
        RestoreResult result = RecoveryBlueprint.restore("backup-1", () -> true, () -> true);
        assertTrue(result.success());
        assertTrue(result.invariantsPassed());
        assertTrue(result.reconciliationPassed());

        RestoreResult fail = RecoveryBlueprint.restore("backup-1", () -> false, () -> true);
        assertTrue(fail.success());
        assertFalse(fail.invariantsPassed());
    }

    @Test
    void twoRegionsCannotExecuteOneOperation() {
        assertTrue(RecoveryBlueprint.canExecuteInTwoRegions("op-1", "us-east", "eu-west"));
        assertFalse(RecoveryBlueprint.canExecuteInTwoRegions("op-1", "us-east", "us-east"));
    }

    @Test
    void deployFromTheGuideSmoke() {
        RecoveryRules rules = RecoveryBlueprint.defaultRules();
        assertEquals(Duration.ofHours(1), rules.backupInterval());
        assertFalse(rules.automaticFailover());
    }
}
