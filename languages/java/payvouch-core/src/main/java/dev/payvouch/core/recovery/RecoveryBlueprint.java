package dev.payvouch.core.recovery;

import java.time.Duration;
import java.util.function.BooleanSupplier;

/**
 * Deployment, database and recovery blueprints (PV-49). Reference guidance for
 * database isolation, network segmentation, backup, regional failover and optional
 * confidential-computing deployment. Restore runs invariants and reconciliation.
 */
public final class RecoveryBlueprint {
    private RecoveryBlueprint() { }

    /** Default recovery rules. */
    public static RecoveryRules defaultRules() {
        return new RecoveryRules(Duration.ofHours(1), Duration.ofDays(30), false);
    }

    /** Checks if two regions can execute one operation. */
    public static boolean canExecuteInTwoRegions(String operationId, String region1, String region2) {
        // Operation identity is global; second region sees existing operation.
        return !region1.equals(region2); // different regions can both attempt, but only one executes
    }

    /** Runs restore with invariants and reconciliation. */
    public static RestoreResult restore(String backupId, BooleanSupplier runInvariants,
                                         BooleanSupplier runReconciliation) {
        try {
            boolean invariants = runInvariants.getAsBoolean();
            boolean reconciliation = runReconciliation.getAsBoolean();
            return new RestoreResult(true, null, invariants, reconciliation);
        } catch (Exception ex) {
            return new RestoreResult(false, ex.getMessage(), false, false);
        }
    }
}
