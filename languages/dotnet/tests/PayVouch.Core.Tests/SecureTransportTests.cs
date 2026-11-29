using PayVouch.Core.Security;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.8-S2-U/I/S: secure transport, message signing and trusted time.</summary>
public class SecureTransportTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static readonly byte[] Key = new byte[32];

    private static async Task<TenantContext> SeedTenantAsync()
    {
        var tenantId = Guid.NewGuid();
        await using var connection = new Npgsql.NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using (var t = new Npgsql.NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection))
        {
            t.Parameters.AddWithValue("t", tenantId);
            await t.ExecuteNonQueryAsync();
        }
        return TenantContext.Create(tenantId);
    }

    [Fact]
    public void Canonical_form_is_deterministic()
    {
        var c1 = MessageSigner.Canonical("n1", 1000, "{\"b\":2,\"a\":1}");
        var c2 = MessageSigner.Canonical("n1", 1000, "{\"a\":1,\"b\":2}");
        Assert.Equal(c1, c2); // key order does not matter
    }

    [Fact]
    public void Sign_and_verify_roundtrip()
    {
        var msg = MessageSigner.Create("{\"amount\":100}", Key);
        Assert.True(MessageSigner.Verify(msg, Key));
    }

    [Fact]
    public void Alteration_is_rejected()
    {
        var msg = MessageSigner.Create("{\"amount\":100}", Key);
        var tampered = msg with { PayloadJson = "{\"amount\":999}" };
        Assert.False(MessageSigner.Verify(tampered, Key));
    }

    [Fact]
    public async Task Replay_is_rejected()
    {
        var tenant = await SeedTenantAsync();
        var store = new NonceStore(TestConnString());
        var msg = MessageSigner.Create("{\"amount\":100}", Key);
        Assert.True(await store.VerifyAsync(tenant, msg, Key, TimeSpan.FromMinutes(5)));
        Assert.False(await store.VerifyAsync(tenant, msg, Key, TimeSpan.FromMinutes(5))); // replay
    }

    [Fact]
    public async Task Skew_is_rejected()
    {
        var tenant = await SeedTenantAsync();
        var store = new NonceStore(TestConnString());
        var old = DateTimeOffset.UtcNow.AddMinutes(-5).ToUnixTimeMilliseconds();
        var msg = MessageSigner.Create("{\"amount\":100}", Key, timestampUnixMs: old);
        Assert.False(await store.VerifyAsync(tenant, msg, Key, TimeSpan.FromMinutes(10), maxSkewMs: 30_000));
    }

    [Fact]
    public void Clock_health_detects_drift()
    {
        var now = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        Assert.True(ClockHealth.IsHealthy(now, now + 1000));
        Assert.False(ClockHealth.IsHealthy(now, now + 60_000));
    }

    [Fact]
    public void Certificate_validation_cannot_be_disabled_in_production()
    {
        var options = new PayVouch.Providers.TlsOptions { Environment = "Production", ValidateServerCertificate = false };
        Assert.Throws<InvalidOperationException>(() => options.Validate());

        var dev = new PayVouch.Providers.TlsOptions { Environment = "Development", ValidateServerCertificate = false };
        dev.Validate(); // allowed outside production
    }
}
