using PayVouch.Core.Screening;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P4.2-S4-U/I/S: screening, KYC and monitoring adapters.</summary>
public class ScreeningServiceTests
{
    private sealed class FakeScreeningAdapter : IScreeningAdapter
    {
        public bool Outage { get; set; }
        public string Status { get; set; } = "CLEAR";
        public Task<ScreeningResult> ScreenAsync(string partyRef, CancellationToken cancellationToken = default)
        {
            if (Outage) throw new InvalidOperationException("screening provider unavailable");
            return Task.FromResult(new ScreeningResult(partyRef, Status, "list-v1", DateTimeOffset.UtcNow));
        }
    }

    [Fact]
    public async Task Hold_rules()
    {
        var adapter = new FakeScreeningAdapter { Status = "HOLD" };
        var service = new ScreeningService(adapter);
        var result = await service.ScreenAsync("party-1");
        Assert.Equal("HOLD", result.Status);
        Assert.Single(service.ReviewQueue);
        Assert.False(ScreeningService.CanProceed("party-1", result));
    }

    [Fact]
    public async Task Provider_outage()
    {
        var adapter = new FakeScreeningAdapter { Outage = true };
        var service = new ScreeningService(adapter);
        await Assert.ThrowsAsync<InvalidOperationException>(() => service.ScreenAsync("party-1"));
    }

    [Fact]
    public async Task Screen_a_test_party_smoke()
    {
        var adapter = new FakeScreeningAdapter { Status = "CLEAR" };
        var service = new ScreeningService(adapter);
        var result = await service.ScreenAsync("party-1");
        Assert.Equal("CLEAR", result.Status);
        Assert.True(ScreeningService.CanProceed("party-1", result));
    }

    [Fact]
    public async Task No_outbound_while_pending()
    {
        var adapter = new FakeScreeningAdapter { Status = "REVIEW" };
        var service = new ScreeningService(adapter);
        var result = await service.ScreenAsync("party-1");
        Assert.False(ScreeningService.CanProceed("party-1", result)); // pending check blocks
    }
}
