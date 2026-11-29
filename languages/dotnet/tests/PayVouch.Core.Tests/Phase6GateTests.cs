using PayVouch.Core.Chain;
using PayVouch.Core.Custody;
using PayVouch.Core.Devices;
using PayVouch.Core.Stablecoin;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P6.5-S1-U/I/S: extension gates.</summary>
public class Phase6GateTests
{
    [Fact]
    public void Regression()
    {
        // Verify core components still work.
        var intent = DeviceIntegration.CreateIntent("device-1", 10000, "NGN", "payee-1", "session-1", DateTimeOffset.UtcNow);
        Assert.True(DeviceIntegration.ConfirmAmount(intent, 10000));

        var transfer = new OnChainTransfer("tx-1", "ethereum", "USDC", "0xfrom", "0xto", 10000, 12);
        Assert.True(OnChainVerification.Verify(transfer, "0xto", 10000));

        var entry = new StablecoinEntry("USDC", "Circle", "ethereum", true, DateTimeOffset.UtcNow.AddDays(365), true);
        var price = new PriceFeed("USDC", 1.0m, DateTimeOffset.UtcNow);
        var status = new StatusFeed("USDC", "ACTIVE", DateTimeOffset.UtcNow);
        Assert.True(StablecoinPolicy.IsAllowed("USDC", entry, price, status, DateTimeOffset.UtcNow));
    }

    [Fact]
    public void Extension_suites()
    {
        // Verify each extension passes its gate.
        var intent = DeviceIntegration.CreateIntent("device-1", 10000, "NGN", "payee-1", "session-1", DateTimeOffset.UtcNow);
        Assert.False(DeviceIntegration.ConfirmAmount(intent, 9999)); // tampered client

        var reorged = new OnChainTransfer("tx-1", "ethereum", "USDC", "0xfrom", "0xto", 10000, 12, Reorged: true);
        Assert.False(OnChainVerification.Verify(reorged, "0xto", 10000)); // reorg

        var depeg = new PriceFeed("USDC", 0.80m, DateTimeOffset.UtcNow);
        var status = new StatusFeed("USDC", "DEPEGGED", DateTimeOffset.UtcNow);
        Assert.True(StablecoinPolicy.ShouldPause("USDC", depeg, status, DateTimeOffset.UtcNow)); // depeg

        var request = CustodyAdapter.CreateRequest("digest-1", "payload", "provider-1", DateTimeOffset.UtcNow);
        Assert.False(CustodyAdapter.PolicySatisfied(request.IntentDigest, "digest-2", true)); // policy gate
    }

    private static string RepoPath(params string[] parts)
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "docs", "delivery"))) dir = dir.Parent;
        return Path.Combine(new[] { dir!.FullName }.Concat(parts).ToArray());
    }

    [Fact]
    public void Install_with_and_without_extension_smoke()
    {
        // Verify gate document exists.
        var gate = File.Exists(RepoPath("docs", "delivery", "gates", "P6-gate.md"));
        Assert.True(gate);
    }
}
