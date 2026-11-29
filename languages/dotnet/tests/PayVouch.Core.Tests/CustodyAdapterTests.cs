using PayVouch.Core.Custody;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P6.4-S1-U/I/S: custody and threshold-signing adapter.</summary>
public class CustodyAdapterTests
{
    private sealed class FakeProvider : ICustodyProvider
    {
        public Task<SigningResponse> SignAsync(SigningRequest request, CancellationToken ct = default)
            => Task.FromResult(new SigningResponse(true, "sig_" + request.RequestId, null));
    }

    [Fact]
    public void Policy_gate()
    {
        var now = DateTimeOffset.UtcNow;
        var request = CustodyAdapter.CreateRequest("digest-1", "payload", "provider-1", now);

        // Policy not satisfied: no signature.
        Assert.False(CustodyAdapter.PolicySatisfied(request.IntentDigest, "digest-2", true));
        Assert.False(CustodyAdapter.PolicySatisfied(request.IntentDigest, "digest-1", false));

        // Policy satisfied.
        Assert.True(CustodyAdapter.PolicySatisfied(request.IntentDigest, "digest-1", true));
    }

    [Fact]
    public async Task Provider_sandbox()
    {
        var provider = new FakeProvider();
        var now = DateTimeOffset.UtcNow;
        var request = CustodyAdapter.CreateRequest("digest-1", "payload", "provider-1", now);

        // Policy satisfied: signature returned.
        var response = await CustodyAdapter.RequestSignatureAsync(provider, request, "digest-1", true);
        Assert.NotNull(response);
        Assert.True(response!.Success);
        Assert.NotNull(response.Signature);

        // Policy not satisfied: no signature.
        var denied = await CustodyAdapter.RequestSignatureAsync(provider, request, "digest-2", true);
        Assert.Null(denied);
    }

    [Fact]
    public async Task One_test_signature_smoke()
    {
        var provider = new FakeProvider();
        var now = DateTimeOffset.UtcNow;
        var request = CustodyAdapter.CreateRequest("digest-1", "payload", "provider-1", now);
        var response = await CustodyAdapter.RequestSignatureAsync(provider, request, "digest-1", true);
        Assert.NotNull(response);
        Assert.True(response!.Success);
    }
}
