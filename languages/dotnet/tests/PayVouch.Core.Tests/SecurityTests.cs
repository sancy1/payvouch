using System.Reflection;
using System.Text.Json;
using PayVouch.Core.Security;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.1-S2-U/I/S: secrets, redaction, safe logging.</summary>
public class SecurityTests
{
    [Fact]
    public void SecretString_never_prints_or_serialises()
    {
        var s = new SecretString("sk_test_supersecretvalue123");
        Assert.Equal("[REDACTED]", s.ToString());
        Assert.Throws<InvalidOperationException>(() => JsonSerializer.Serialize(s));
        Assert.Throws<InvalidOperationException>(() => JsonSerializer.Deserialize<SecretString>("\"x\""));
        Assert.Equal("sk_test_supersecretvalue123", s.Reveal());
    }

    [Fact]
    public void Sensitive_never_prints_or_serialises()
    {
        var s = new Sensitive<string>("payer-123");
        Assert.Equal("[REDACTED]", s.ToString());
        var options = new JsonSerializerOptions();
        options.Converters.Add(new SensitiveJsonConverterFactory());
        Assert.Throws<InvalidOperationException>(() => JsonSerializer.Serialize(s, options));
        // Default serialisation has no public properties, so it cannot leak the value either.
        Assert.DoesNotContain("payer-123", JsonSerializer.Serialize(s));
        Assert.Equal("payer-123", s.Reveal());
    }

    [Fact]
    public void LogRedactor_redacts_card_numbers_key_prefixes_and_assignments()
    {
        Assert.Equal("card [REDACTED] declined", LogRedactor.Redact("card 4111 1111 1111 1111 declined"));
        Assert.DoesNotContain("4111", LogRedactor.Redact("card 4111 1111 1111 1111 declined"));
        Assert.Equal("key [REDACTED]", LogRedactor.Redact("key sk_live_abc123def456ghi789jkl"));
        Assert.Equal("api_key: [REDACTED]", LogRedactor.Redact("api_key: \"supersecretvalue123456\""));
        Assert.Equal("order 12345 ok", LogRedactor.Redact("order 12345 ok"));
    }

    [Fact]
    public void SecretGuard_refuses_live_key_in_development()
    {
        Assert.Throws<InvalidOperationException>(() =>
            SecretGuard.EnsureNotLiveInDevelopment("Development", new SecretString("sk_live_abc123"), "provider.key"));
        SecretGuard.EnsureNotLiveInDevelopment("Development", new SecretString("sk_test_abc123"), "provider.key"); // test key OK
        SecretGuard.EnsureNotLiveInDevelopment("Production", new SecretString("sk_live_abc123"), "provider.key"); // prod OK
    }

    private sealed class MutableSecretSource : ISecretSource
    {
        public string Value = "first";
        public Task<SecretString> GetAsync(string name, CancellationToken cancellationToken = default) =>
            Task.FromResult(new SecretString(Value));
    }

    private sealed class TestTimeProvider : TimeProvider
    {
        private DateTimeOffset _now = DateTimeOffset.UtcNow;
        public override DateTimeOffset GetUtcNow() => _now;
        public void Advance(TimeSpan by) => _now += by;
    }

    [Fact]
    public async Task CachedSecretSource_picks_up_rotation_after_ttl()
    {
        var inner = new MutableSecretSource();
        var time = new TestTimeProvider();
        var cache = new CachedSecretSource(inner, TimeSpan.FromMinutes(5), time);
        Assert.Equal("first", (await cache.GetAsync("k")).Reveal());
        inner.Value = "second"; // rotate
        Assert.Equal("first", (await cache.GetAsync("k")).Reveal()); // still cached
        time.Advance(TimeSpan.FromMinutes(6));
        Assert.Equal("second", (await cache.GetAsync("k")).Reveal()); // rotation picked up
        cache.Invalidate();
        inner.Value = "third";
        Assert.Equal("third", (await cache.GetAsync("k")).Reveal()); // immediate hook
    }

    [Fact]
    public void No_public_api_accepts_card_number_cvv_or_pin()
    {
        var forbidden = new[] { "cardnumber", "card_number", "cvv", "cvc", "pin", "pan" };
        var core = typeof(SecretString).Assembly;
        foreach (var type in core.GetExportedTypes())
        foreach (var method in type.GetMethods(BindingFlags.Public | BindingFlags.Instance | BindingFlags.Static | BindingFlags.DeclaredOnly))
        foreach (var p in method.GetParameters())
            Assert.DoesNotContain(forbidden, f => (p.Name ?? "").Replace("_", "").Equals(f, StringComparison.OrdinalIgnoreCase));
    }

    [Fact]
    public void No_public_type_leaks_secrets_via_tostring()
    {
        var core = typeof(SecretString).Assembly;
        foreach (var type in core.GetExportedTypes())
        {
            if (type == typeof(SecretString) || type == typeof(Sensitive<>)) continue;
            var suspicious = type.GetProperties(BindingFlags.Public | BindingFlags.Instance)
                .Where(p => p.PropertyType == typeof(string) &&
                    (p.Name.Contains("Secret", StringComparison.OrdinalIgnoreCase) ||
                     p.Name.Contains("Key", StringComparison.OrdinalIgnoreCase) ||
                     p.Name.Contains("Password", StringComparison.OrdinalIgnoreCase) ||
                     p.Name.Contains("Token", StringComparison.OrdinalIgnoreCase)));
            Assert.Empty(suspicious.Select(p => $"{type.Name}.{p.Name}"));
        }
    }
}
