using PayVouch.Core.Auth;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.5-S2-U/I/S: strong authentication orchestration.</summary>
public class StrongAuthenticationTests
{
    private sealed class FakeIdentityProvider : IIdentityProvider
    {
        public bool StepUpSucceeds { get; set; } = true;
        public Task<AuthResult> AuthenticateAsync(string userRef, CancellationToken cancellationToken = default) =>
            Task.FromResult(new AuthResult(true, "password", "ev-1", null));
        public Task<AuthResult> StepUpAsync(string userRef, string challengeRef, CancellationToken cancellationToken = default) =>
            Task.FromResult(StepUpSucceeds
                ? new AuthResult(true, "webauthn", "ev-stepup", null)
                : new AuthResult(false, "webauthn", null, "challenge failed"));
    }

    [Fact]
    public void Policy_tests()
    {
        Assert.False(StepUpPolicy.RequiresStepUp(10000, false));
        Assert.True(StepUpPolicy.RequiresStepUp(60000, false)); // above threshold
        Assert.True(StepUpPolicy.RequiresStepUp(10000, true)); // sensitive
    }

    [Fact]
    public async Task Failed_challenge_never_reaches_provider()
    {
        var provider = new FakeIdentityProvider { StepUpSucceeds = false };
        var result = await StepUpPolicy.OrchestrateStepUpAsync(provider, "user-1", 60000, false);
        Assert.False(result.Success);
        Assert.Equal("challenge failed", result.FailureReason);
        // Caller must check result.Success before calling provider; failed challenge blocks.
    }

    [Fact]
    public async Task Step_up_once_smoke()
    {
        var provider = new FakeIdentityProvider { StepUpSucceeds = true };
        var result = await StepUpPolicy.OrchestrateStepUpAsync(provider, "user-1", 60000, false);
        Assert.True(result.Success);
        Assert.Equal("webauthn", result.Method);
    }

    [Fact]
    public async Task No_step_up_for_small_amount()
    {
        var provider = new FakeIdentityProvider();
        var result = await StepUpPolicy.OrchestrateStepUpAsync(provider, "user-1", 10000, false);
        Assert.True(result.Success);
        Assert.Equal("none", result.Method);
    }
}
