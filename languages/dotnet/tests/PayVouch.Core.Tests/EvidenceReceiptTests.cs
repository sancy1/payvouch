using PayVouch.Core.Evidence;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P4.4-S1-U/I/S: portable payment evidence receipt.</summary>
public class EvidenceReceiptTests
{
    private static List<EvidenceRecord> Records() => new()
    {
        new("intent", "op-1", "amount=10000|currency=NGN"),
        new("approval", "appr-1", "digest=abc"),
        new("risk", "risk-1", "decision=allow"),
        new("attempt", "att-1", "provider=fake|status=accepted"),
    };

    [Fact]
    public void Tamper_and_disclosure()
    {
        var receipt = EvidenceReceiptService.Create(Records(), "secret");
        Assert.True(EvidenceReceiptService.Verify(receipt, "secret"));

        // Tamper: change a record.
        var tampered = receipt with
        {
            Records = receipt.Records.Select(r => r.Id == "op-1" ? r with { Data = "amount=99999" } : r).ToList(),
        };
        Assert.False(EvidenceReceiptService.Verify(tampered, "secret"));

        // Wrong secret fails.
        Assert.False(EvidenceReceiptService.Verify(receipt, "wrong"));
    }

    [Fact]
    public void Export_and_verify_smoke()
    {
        var receipt = EvidenceReceiptService.Create(Records(), "secret");
        Assert.True(EvidenceReceiptService.Verify(receipt, "secret"));
        Assert.Equal(4, receipt.Records.Count);
    }
}
