using PayVouch.Core.Auth;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.5-S3-U/I/S: multi-party approval.</summary>
public class MultiPartyApprovalTests
{
    [Fact]
    public void Quorum_tests()
    {
        var approval = new MultiPartyApproval("digest-1", "initiator", 2);
        var now = DateTimeOffset.UtcNow;

        // Too few: 1 approval.
        approval.AddApproval("approver-1", now, TimeSpan.FromMinutes(10));
        Assert.False(approval.IsQuorumMet(now));

        // Quorum: 2 approvals.
        approval.AddApproval("approver-2", now, TimeSpan.FromMinutes(10));
        Assert.True(approval.IsQuorumMet(now));
    }

    [Fact]
    public void Initiator_excluded()
    {
        var approval = new MultiPartyApproval("digest-1", "initiator", 2);
        var now = DateTimeOffset.UtcNow;
        Assert.False(approval.AddApproval("initiator", now, TimeSpan.FromMinutes(10)));
    }

    [Fact]
    public void Repeated_approval_rejected()
    {
        var approval = new MultiPartyApproval("digest-1", "initiator", 2);
        var now = DateTimeOffset.UtcNow;
        Assert.True(approval.AddApproval("approver-1", now, TimeSpan.FromMinutes(10)));
        Assert.False(approval.AddApproval("approver-1", now, TimeSpan.FromMinutes(10))); // repeated
    }

    [Fact]
    public void Expired_approvals_rejected()
    {
        var approval = new MultiPartyApproval("digest-1", "initiator", 2);
        var now = DateTimeOffset.UtcNow;
        approval.AddApproval("approver-1", now, TimeSpan.FromMinutes(1));
        approval.AddApproval("approver-2", now, TimeSpan.FromMinutes(1));
        var future = now.AddMinutes(2);
        Assert.False(approval.IsQuorumMet(future)); // expired
    }

    [Fact]
    public void Revocation()
    {
        var approval = new MultiPartyApproval("digest-1", "initiator", 2);
        var now = DateTimeOffset.UtcNow;
        approval.AddApproval("approver-1", now, TimeSpan.FromMinutes(10));
        approval.AddApproval("approver-2", now, TimeSpan.FromMinutes(10));
        Assert.True(approval.IsQuorumMet(now));
        approval.RevokeApproval("approver-1");
        Assert.False(approval.IsQuorumMet(now)); // revoked
    }

    [Fact]
    public async Task Concurrent_approvals()
    {
        var approval = new MultiPartyApproval("digest-1", "initiator", 2);
        var now = DateTimeOffset.UtcNow;
        await Task.WhenAll(
            Task.Run(() => approval.AddApproval("approver-1", now, TimeSpan.FromMinutes(10))),
            Task.Run(() => approval.AddApproval("approver-2", now, TimeSpan.FromMinutes(10))));
        Assert.True(approval.IsQuorumMet(now));
    }

    [Fact]
    public void Emergency_override_logged()
    {
        var approval = new MultiPartyApproval("digest-1", "initiator", 2);
        var now = DateTimeOffset.UtcNow;
        approval.EmergencyOverride("urgent payment", "admin-1", now);
        Assert.Single(approval.Overrides);
        Assert.Equal("urgent payment", approval.Overrides[0].Justification);
    }

    [Fact]
    public void Two_person_approval_smoke()
    {
        var approval = new MultiPartyApproval("digest-1", "initiator", 2);
        var now = DateTimeOffset.UtcNow;
        approval.AddApproval("approver-1", now, TimeSpan.FromMinutes(10));
        approval.AddApproval("approver-2", now, TimeSpan.FromMinutes(10));
        Assert.True(approval.IsQuorumMet(now));
    }
}
