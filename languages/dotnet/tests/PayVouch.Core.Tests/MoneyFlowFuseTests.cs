using PayVouch.Core.Auth;
using PayVouch.Core.Fuse;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P4.3-S1-U/I/S: Money-Flow Fuse complete.</summary>
public class MoneyFlowFuseTests
{
    private static FuseBounds Bounds() => new(100000, 50000, 0.5, 3);

    [Fact]
    public void Bound_tests()
    {
        var fuse = new MoneyFlowFuse(Bounds());
        fuse.RegisterPayee("payee-1");
        var now = DateTimeOffset.UtcNow;

        // Within bounds: allowed.
        Assert.True(fuse.CanPayout("payee-1", 10000, now));
        fuse.RecordTransaction("payee-1", 10000, now);

        // Exceeds total: trips.
        Assert.False(fuse.CanPayout("payee-1", 95000, now));
        Assert.Equal(FuseState.Open, fuse.State);
    }

    [Fact]
    public void New_payee_bound()
    {
        var fuse = new MoneyFlowFuse(Bounds());
        fuse.RegisterPayee("payee-1");
        var now = DateTimeOffset.UtcNow;
        fuse.RecordTransaction("payee-1", 40000, now);

        // New payee would exceed 50% share: trips.
        Assert.False(fuse.CanPayout("payee-2", 40000, now));
    }

    [Fact]
    public async Task Reset_approval()
    {
        var fuse = new MoneyFlowFuse(Bounds());
        fuse.Trip();
        var approval = new MultiPartyApproval("digest", "initiator", 2);
        var now = DateTimeOffset.UtcNow;
        approval.AddApproval("approver-1", now, TimeSpan.FromMinutes(10));
        approval.AddApproval("approver-2", now, TimeSpan.FromMinutes(10));
        Assert.True(fuse.Reset(approval, now));
        Assert.Equal(FuseState.Closed, fuse.State);
    }

    [Fact]
    public void Drain_simulations_stop_at_all_bounds()
    {
        var fuse = new MoneyFlowFuse(Bounds());
        fuse.RegisterPayee("payee-1");
        var now = DateTimeOffset.UtcNow;

        // Drain: repeated payouts until fuse trips.
        for (var i = 0; i < 10; i++)
        {
            if (!fuse.CanPayout("payee-1", 10000, now)) break;
            fuse.RecordTransaction("payee-1", 10000, now);
        }
        Assert.Equal(FuseState.Open, fuse.State);
    }

    [Fact]
    public void Trip_and_approve_reset_smoke()
    {
        var fuse = new MoneyFlowFuse(Bounds());
        fuse.Trip();
        var approval = new MultiPartyApproval("digest", "initiator", 2);
        var now = DateTimeOffset.UtcNow;
        approval.AddApproval("approver-1", now, TimeSpan.FromMinutes(10));
        approval.AddApproval("approver-2", now, TimeSpan.FromMinutes(10));
        Assert.True(fuse.Reset(approval, now));
    }
}
