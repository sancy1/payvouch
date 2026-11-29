namespace PayVouch.Core.Security;

/// <summary>
/// Caches secrets for a short TTL so rotation is picked up without a restart.
/// Rotation hook: the underlying <see cref="ISecretSource"/> is re-queried after the TTL expires;
/// a rotated value is picked up on the next call after expiry. For immediate rotation, use
/// <see cref="Invalidate"/>.
/// </summary>
public sealed class CachedSecretSource : ISecretSource
{
    private readonly ISecretSource _inner;
    private readonly TimeSpan _ttl;
    private readonly TimeProvider _time;
    private readonly Dictionary<string, (SecretString Value, DateTimeOffset ExpiresAt)> _cache = new(StringComparer.Ordinal);
    private readonly object _gate = new();

    public CachedSecretSource(ISecretSource inner, TimeSpan ttl, TimeProvider? time = null)
    {
        _inner = inner;
        _ttl = ttl;
        _time = time ?? TimeProvider.System;
    }

    public async Task<SecretString> GetAsync(string name, CancellationToken cancellationToken = default)
    {
        lock (_gate)
        {
            if (_cache.TryGetValue(name, out var entry) && entry.ExpiresAt > _time.GetUtcNow())
                return entry.Value;
        }
        var value = await _inner.GetAsync(name, cancellationToken).ConfigureAwait(false);
        lock (_gate)
            _cache[name] = (value, _time.GetUtcNow() + _ttl);
        return value;
    }

    /// <summary>Drops cached values so the next call re-reads the source (rotation hook).</summary>
    public void Invalidate()
    {
        lock (_gate) _cache.Clear();
    }
}
