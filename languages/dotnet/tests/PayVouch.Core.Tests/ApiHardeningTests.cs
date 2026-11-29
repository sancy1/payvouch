using PayVouch.Core.Security;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.6-S1-U/I/S: API and checkout hardening.</summary>
public class ApiHardeningTests
{
    [Fact]
    public void Csp_and_script_inventory()
    {
        var csp = ContentSecurityPolicy.Build();
        Assert.Contains("default-src 'self'", csp);
        Assert.Contains("frame-ancestors 'none'", csp);
        Assert.Contains("base-uri 'self'", csp);
    }

    [Fact]
    public void Velocity_limits()
    {
        var limiter = new VelocityLimiter(3, TimeSpan.FromMinutes(1));
        var now = DateTimeOffset.UtcNow;
        Assert.True(limiter.IsAllowed("ip-1", now));
        Assert.True(limiter.IsAllowed("ip-1", now));
        Assert.True(limiter.IsAllowed("ip-1", now));
        Assert.False(limiter.IsAllowed("ip-1", now)); // 4th blocked
        Assert.True(limiter.IsAllowed("ip-2", now)); // different key allowed
    }

    [Fact]
    public void Input_limits()
    {
        Assert.True(InputLimits.IsValidLength("short"));
        Assert.False(InputLimits.IsValidLength(new string('x', InputLimits.MaxStringLength + 1)));
    }

    [Fact]
    public void Outbound_allow_list()
    {
        var allowed = new List<string> { "api.example.com", "pay.example.com" };
        Assert.True(InputLimits.IsAllowedOutbound("https://api.example.com/pay", allowed));
        Assert.False(InputLimits.IsAllowedOutbound("https://evil.com/pay", allowed));
        Assert.False(InputLimits.IsAllowedOutbound("http://api.example.com/pay", allowed)); // http blocked
    }

    [Fact]
    public void Hardening_cannot_be_disabled_in_production()
    {
        // Middleware always sets headers; no opt-out flag.
        var middlewareType = typeof(PayVouch.AspNetCore.PayVouchSecurityMiddleware);
        var properties = middlewareType.GetProperties();
        Assert.DoesNotContain(properties, p => p.Name.Contains("Disable", StringComparison.OrdinalIgnoreCase));
    }
}
