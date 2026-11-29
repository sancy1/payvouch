using Microsoft.AspNetCore.Http;
using PayVouch.Core.Security;

namespace PayVouch.AspNetCore;

/// <summary>
/// API and checkout hardening middleware (PV-38). Adds security headers, CSP,
/// and velocity limits. Cannot be silently disabled in production.
/// </summary>
public sealed class PayVouchSecurityMiddleware
{
    private readonly RequestDelegate _next;
    private readonly VelocityLimiter _limiter;
    private readonly bool _isProduction;

    public PayVouchSecurityMiddleware(RequestDelegate next, VelocityLimiter? limiter = null, bool isProduction = true)
    {
        _next = next;
        _limiter = limiter ?? new VelocityLimiter(100, TimeSpan.FromMinutes(1));
        _isProduction = isProduction;
    }

    public async Task InvokeAsync(HttpContext context)
    {
        // Velocity limit by IP.
        var ip = context.Connection.RemoteIpAddress?.ToString() ?? "unknown";
        if (!_limiter.IsAllowed(ip, DateTimeOffset.UtcNow))
        {
            context.Response.StatusCode = 429;
            await context.Response.WriteAsync("Too many requests").ConfigureAwait(false);
            return;
        }

        // Security headers.
        context.Response.Headers["X-Content-Type-Options"] = "nosniff";
        context.Response.Headers["X-Frame-Options"] = "DENY";
        context.Response.Headers["X-XSS-Protection"] = "1; mode=block";
        context.Response.Headers["Referrer-Policy"] = "strict-origin-when-cross-origin";
        context.Response.Headers["Content-Security-Policy"] = ContentSecurityPolicy.Build();

        // Input limits: reject oversized bodies.
        if (context.Request.ContentLength > InputLimits.MaxBodySize)
        {
            context.Response.StatusCode = 413;
            await context.Response.WriteAsync("Request too large").ConfigureAwait(false);
            return;
        }

        await _next(context).ConfigureAwait(false);
    }
}
