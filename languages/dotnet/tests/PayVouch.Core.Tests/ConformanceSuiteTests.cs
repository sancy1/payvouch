using PayVouch.Conformance;
using PayVouch.Testing;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>The public conformance suite must pass against the reference fake adapter â€”
/// proving third parties can run the same checks against their own adapters.</summary>
public class ConformanceSuiteTests
{
    [Fact]
    public async Task Fake_provider_passes_public_conformance_suite()
    {
        var report = await ProviderConformanceSuite.RunAsync(() => new FakeProvider());
        Assert.True(report.Passed, report.ToString());
    }
}
