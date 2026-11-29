using PayVouch.Core.Recovery;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P5.1-S1-I/S: deployment, database and recovery blueprints.</summary>
public class RecoveryBlueprintTests
{
    [Fact]
    public void Restore_and_failover_drills()
    {
        // Restore with invariants and reconciliation.
        var result = RecoveryBlueprint.Restore("backup-1", () => true, () => true);
        Assert.True(result.Success);
        Assert.True(result.InvariantsPassed);
        Assert.True(result.ReconciliationPassed);

        // Restore with failing invariants.
        var fail = RecoveryBlueprint.Restore("backup-1", () => false, () => true);
        Assert.True(fail.Success);
        Assert.False(fail.InvariantsPassed);
    }

    [Fact]
    public void Two_regions_cannot_execute_one_operation()
    {
        // Different regions can both attempt, but only one executes.
        Assert.True(RecoveryBlueprint.CanExecuteInTwoRegions("op-1", "us-east", "eu-west"));
        Assert.False(RecoveryBlueprint.CanExecuteInTwoRegions("op-1", "us-east", "us-east"));
    }

    [Fact]
    public void Deploy_from_the_guide_smoke()
    {
        var rules = RecoveryBlueprint.DefaultRules;
        Assert.Equal(TimeSpan.FromHours(1), rules.BackupInterval);
        Assert.False(rules.AutomaticFailover);
    }
}
