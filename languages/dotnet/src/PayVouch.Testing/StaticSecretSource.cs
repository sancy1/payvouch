using PayVouch.Core.Security;

namespace PayVouch.Testing;

/// <summary>Static secret source for tests. Never used in production configuration.</summary>
public sealed class StaticSecretSource : ISecretSource
{
    private readonly Dictionary<string, SecretString> _secrets;

    public StaticSecretSource(params (string Name, string Value)[] secrets) =>
        _secrets = secrets.ToDictionary(s => s.Name, s => new SecretString(s.Value), StringComparer.Ordinal);

    public Task<SecretString> GetAsync(string name, CancellationToken cancellationToken = default) =>
        Task.FromResult(_secrets.TryGetValue(name, out var s)
            ? s
            : throw new InvalidOperationException($"Unknown secret '{name}'."));
}
