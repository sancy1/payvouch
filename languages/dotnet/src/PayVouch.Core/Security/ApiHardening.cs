using System.Collections.Concurrent;

namespace PayVouch.Core.Security;

/// <summary>Content Security Policy builder.</summary>
public static class ContentSecurityPolicy
{
    /// <summary>Builds a strict CSP for payment pages.</summary>
    public static string Build(string scriptSrc = "'self'", string connectSrc = "'self'")
    {
        return $"default-src 'self'; script-src {scriptSrc}; connect-src {connectSrc}; img-src 'self' data:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'self'; form-action 'self'";
    }
}

/// <summary>Velocity limiter: max requests per window per key.</summary>
public sealed class VelocityLimiter
{
    private readonly ConcurrentDictionary<string, Queue<DateTimeOffset>> _requests = new();
    private readonly int _maxRequests;
    private readonly TimeSpan _window;

    public VelocityLimiter(int maxRequests, TimeSpan window)
    {
        _maxRequests = maxRequests;
        _window = window;
    }

    /// <summary>Checks if a request is allowed. Returns true if under limit.</summary>
    public bool IsAllowed(string key, DateTimeOffset now)
    {
        var queue = _requests.GetOrAdd(key, _ => new Queue<DateTimeOffset>());
        lock (queue)
        {
            while (queue.Count > 0 && now - queue.Peek() > _window) queue.Dequeue();
            if (queue.Count >= _maxRequests) return false;
            queue.Enqueue(now);
            return true;
        }
    }
}

/// <summary>Input limits and outbound allow-list.</summary>
public static class InputLimits
{
    /// <summary>Max request body size (bytes).</summary>
    public const int MaxBodySize = 1_048_576; // 1 MB

    /// <summary>Max string length for inputs.</summary>
    public const int MaxStringLength = 4096;

    /// <summary>Validates input length.</summary>
    public static bool IsValidLength(string? input) => input is null || input.Length <= MaxStringLength;

    /// <summary>Outbound allow-list: only https to allowed hosts.</summary>
    public static bool IsAllowedOutbound(string url, IReadOnlyList<string> allowedHosts)
    {
        if (!Uri.TryCreate(url, UriKind.Absolute, out var uri)) return false;
        if (uri.Scheme != Uri.UriSchemeHttps) return false;
        return allowedHosts.Any(h => uri.Host.Equals(h, StringComparison.OrdinalIgnoreCase));
    }
}
