using PayVouch.Core.Chain;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P6.2-S1-U/I/S: on-chain verification and finality.</summary>
public class OnChainVerificationTests
{
    [Fact]
    public void Policy()
    {
        var transfer = new OnChainTransfer("tx-1", "ethereum", "USDC", "0xfrom", "0xto", 10000, 12);
        Assert.True(OnChainVerification.Verify(transfer, "0xto", 10000));

        // Wrong recipient.
        Assert.False(OnChainVerification.Verify(transfer, "0xother", 10000));

        // Wrong amount.
        Assert.False(OnChainVerification.Verify(transfer, "0xto", 9999));

        // Insufficient confirmations.
        var lowConf = transfer with { Confirmations = 5 };
        Assert.False(OnChainVerification.Verify(lowConf, "0xto", 10000));
    }

    [Fact]
    public void Reorg_and_look_alike_token()
    {
        // Reorged transfer.
        var reorged = new OnChainTransfer("tx-1", "ethereum", "USDC", "0xfrom", "0xto", 10000, 12, Reorged: true);
        Assert.False(OnChainVerification.Verify(reorged, "0xto", 10000));

        // Look-alike token.
        var fake = new OnChainTransfer("tx-1", "ethereum", "FAKE", "0xfrom", "0xto", 10000, 12);
        Assert.False(OnChainVerification.Verify(fake, "0xto", 10000));
    }

    [Fact]
    public void Verify_one_transfer_smoke()
    {
        var transfer = new OnChainTransfer("tx-1", "polygon", "USDC", "0xfrom", "0xto", 10000, 128);
        Assert.True(OnChainVerification.Verify(transfer, "0xto", 10000));
    }
}
