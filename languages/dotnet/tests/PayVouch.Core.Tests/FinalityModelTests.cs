using PayVouch.Core.Settlement;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P4.1-S2-U/I/S: settlement and finality model.</summary>
public class FinalityModelTests
{
    private static FinalityProfile Profile(bool canReverse = true, bool verified = true) =>
        new("fake", canReverse, TimeSpan.FromHours(24), verified, DateTimeOffset.UtcNow.AddDays(-1));

    [Fact]
    public void Query_rules()
    {
        var profile = Profile();
        // Settled, verified, within limit: release allowed.
        Assert.True(FinalityModel.MayRelease(profile, SettlementStage.Settled, 10000, 50000));
        // Not settled: denied.
        Assert.False(FinalityModel.MayRelease(profile, SettlementStage.Clearing, 10000, 50000));
        // Exceeds limit: denied.
        Assert.False(FinalityModel.MayRelease(profile, SettlementStage.Settled, 60000, 50000));
        // Not verified: denied.
        Assert.False(FinalityModel.MayRelease(Profile(verified: false), SettlementStage.Settled, 10000, 50000));
    }

    [Fact]
    public void Reversal_after_success()
    {
        var profile = Profile(canReverse: true);
        var settledAt = DateTimeOffset.UtcNow.AddHours(-1);
        var now = DateTimeOffset.UtcNow;
        // Within reversal window: can reverse.
        Assert.True(FinalityModel.CanReverse(profile, SettlementStage.Settled, settledAt, now));
        // After window: cannot reverse.
        Assert.False(FinalityModel.CanReverse(profile, SettlementStage.Settled, settledAt.AddHours(-25), now));
        // Not settled: cannot reverse.
        Assert.False(FinalityModel.CanReverse(profile, SettlementStage.Clearing, settledAt, now));
    }

    [Fact]
    public void May_I_release_query_smoke()
    {
        var profile = Profile();
        Assert.True(FinalityModel.MayRelease(profile, SettlementStage.Settled, 10000, 50000));
    }
}
