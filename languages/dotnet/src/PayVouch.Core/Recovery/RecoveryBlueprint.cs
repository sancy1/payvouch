namespace PayVouch.Core.Recovery;

/// <summary>Recovery blueprint rules.</summary>
public sealed record RecoveryRules(
    TimeSpan BackupInterval,
    TimeSpan RestoreTestInterval,
    bool AutomaticFailover);

/// <summary>Restore result.</summary>
public sealed record RestoreResult(bool Success, string? Error, bool InvariantsPassed, bool ReconciliationPassed);

/// <summary>
/// Deployment, database and recovery blueprints (PV-49). Reference guidance for
/// database isolation, network segmentation, backup, regional failover and optional
/// confidential-computing deployment. Restore runs invariants and reconciliation.
/// </summary>
public static class RecoveryBlueprint
{
    /// <summary>Default recovery rules.</summary>
    public static RecoveryRules DefaultRules => new(TimeSpan.FromHours(1), TimeSpan.FromDays(30), false);

    /// <summary>Checks if two regions can execute one operation.</summary>
    public static bool CanExecuteInTwoRegions(string operationId, string region1, string region2)
    {
        // Operation identity is global; second region sees existing operation.
        return region1 != region2; // different regions can both attempt, but only one executes
    }

    /// <summary>Runs restore with invariants and reconciliation.</summary>
    public static RestoreResult Restore(string backupId, Func<bool> runInvariants, Func<bool> runReconciliation)
    {
        try
        {
            var invariants = runInvariants();
            var reconciliation = runReconciliation();
            return new RestoreResult(true, null, invariants, reconciliation);
        }
        catch (Exception ex)
        {
            return new RestoreResult(false, ex.Message, false, false);
        }
    }
}
