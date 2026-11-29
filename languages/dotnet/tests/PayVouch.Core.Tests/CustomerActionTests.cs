using PayVouch.Core.Actions;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.4-S2-U/I/S: customer-action orchestration.</summary>
public class CustomerActionTests
{
    private readonly ActionOrchestrator _orchestrator = new();

    [Fact]
    public void Action_types_with_expiry_and_resumption()
    {
        var action = ActionOrchestrator.CreateAction(ActionKind.Redirect, "https://pay.example.com/pay", "op-1", TimeSpan.FromMinutes(10));
        Assert.Equal(ActionKind.Redirect, action.Kind);
        Assert.True(action.ExpiresAt > DateTimeOffset.UtcNow);
        Assert.False(string.IsNullOrEmpty(action.ResumptionCode));
    }

    [Fact]
    public void Expiry_tests()
    {
        var action = ActionOrchestrator.CreateAction(ActionKind.Redirect, "https://pay.example.com/pay", "op-1", TimeSpan.FromSeconds(1));
        var now = DateTimeOffset.UtcNow.AddSeconds(2);
        Assert.True(ActionOrchestrator.IsExpired(action, now));
        Assert.False(ActionOrchestrator.ValidateReturn(action, action.ResumptionCode, now)); // expired return rejected
    }

    [Fact]
    public void Forged_return_rejected()
    {
        var action = ActionOrchestrator.CreateAction(ActionKind.Redirect, "https://pay.example.com/pay", "op-1", TimeSpan.FromMinutes(10));
        var now = DateTimeOffset.UtcNow;
        Assert.False(ActionOrchestrator.ValidateReturn(action, "wrong-token", now));
        Assert.True(ActionOrchestrator.ValidateReturn(action, action.ResumptionCode, now));
    }

    [Fact]
    public void Abandonment_expires()
    {
        var action = ActionOrchestrator.CreateAction(ActionKind.Otp, "https://pay.example.com/otp", "op-1", TimeSpan.FromMinutes(5));
        var now = DateTimeOffset.UtcNow.AddMinutes(6);
        Assert.True(ActionOrchestrator.IsExpired(action, now));
        Assert.False(ActionOrchestrator.ValidateReturn(action, action.ResumptionCode, now));
    }

    [Fact]
    public void Open_redirect_checks()
    {
        Assert.Throws<ArgumentException>(() => ActionOrchestrator.CreateAction(ActionKind.Redirect, "http://insecure.com", "op-1", TimeSpan.FromMinutes(1)));
        Assert.Throws<ArgumentException>(() => ActionOrchestrator.CreateAction(ActionKind.Redirect, "javascript:alert(1)", "op-1", TimeSpan.FromMinutes(1)));
        Assert.Throws<ArgumentException>(() => ActionOrchestrator.CreateAction(ActionKind.Redirect, "//evil.com", "op-1", TimeSpan.FromMinutes(1)));
        Assert.Throws<ArgumentException>(() => ActionOrchestrator.CreateAction(ActionKind.Redirect, "data:text/html,<script>", "op-1", TimeSpan.FromMinutes(1)));
        // https allowed.
        var action = ActionOrchestrator.CreateAction(ActionKind.Redirect, "https://pay.example.com/pay", "op-1", TimeSpan.FromMinutes(1));
        Assert.Equal("https://pay.example.com/pay", action.Url);
    }

    [Fact]
    public void Three_d_secure_is_provider_run()
    {
        // The library orchestrates; it does not run 3DS itself.
        var action = ActionOrchestrator.CreateAction(ActionKind.ThreeDSecure, "https://provider.example.com/3ds", "op-1", TimeSpan.FromMinutes(5));
        Assert.Equal(ActionKind.ThreeDSecure, action.Kind);
        Assert.Contains("provider", action.Url);
    }

    [Fact]
    public void Redirect_and_return_smoke()
    {
        var action = ActionOrchestrator.CreateAction(ActionKind.Redirect, "https://pay.example.com/pay", "op-1", TimeSpan.FromMinutes(10));
        var now = DateTimeOffset.UtcNow;
        Assert.True(ActionOrchestrator.ValidateReturn(action, action.ResumptionCode, now));
    }
}
