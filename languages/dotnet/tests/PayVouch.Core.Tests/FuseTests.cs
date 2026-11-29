using Npgsql;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.9-S1-U/I/S: Money-Flow Fuse, first version.</summary>
public class FuseTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=10";
    }

    private static async Task<TenantContext> SeedTenantAsync()
    {
        var tenantId = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using (var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection))
        {
            t.Parameters.AddWithValue("t", tenantId);
            await t.ExecuteNonQueryAsync();
        }
        return TenantContext.Create(tenantId);
    }

    [Fact]
    public async Task Threshold_tests_trip_fuse()
    {
        var tenant = await SeedTenantAsync();
        var store = new FuseStore(TestConnString());
        var limits = new FuseStore.FuseLimits(TotalLimitMinor: 1000, RateLimitPerMinute: 100);

        Assert.True(await store.TryReserveAsync(tenant, "paystack", "OUTBOUND", 500, limits));
        Assert.True(await store.TryReserveAsync(tenant, "paystack", "OUTBOUND", 500, limits));
        // Third would exceed total limit (1500 > 1000) â†’ trips.
        Assert.False(await store.TryReserveAsync(tenant, "paystack", "OUTBOUND", 100, limits));
        Assert.Equal("TRIPPED", await store.GetStateAsync(tenant, "paystack", "OUTBOUND"));
    }

    [Fact]
    public async Task Concurrent_drain_stops_at_bound()
    {
        var tenant = await SeedTenantAsync();
        var store = new FuseStore(TestConnString());
        var limits = new FuseStore.FuseLimits(TotalLimitMinor: 1000, RateLimitPerMinute: 10000);

        // 100 concurrent reservations of 100 each on a total limit of 1000: at most 10 succeed.
        var tasks = Enumerable.Range(0, 100).Select(_ => Task.Run(() =>
            store.TryReserveAsync(tenant, "paystack", "OUTBOUND", 100, limits))).ToList();
        var results = await Task.WhenAll(tasks);
        var succeeded = results.Count(r => r);
        Assert.Equal(10, succeeded);
        Assert.Equal("TRIPPED", await store.GetStateAsync(tenant, "paystack", "OUTBOUND"));
    }

    [Fact]
    public async Task Trip_and_reset_smoke()
    {
        var tenant = await SeedTenantAsync();
        var store = new FuseStore(TestConnString());
        var limits = new FuseStore.FuseLimits(TotalLimitMinor: 100, RateLimitPerMinute: 1000);

        Assert.True(await store.TryReserveAsync(tenant, "paystack", "OUTBOUND", 100, limits));
        Assert.False(await store.TryReserveAsync(tenant, "paystack", "OUTBOUND", 1, limits)); // trips
        Assert.Equal("TRIPPED", await store.GetStateAsync(tenant, "paystack", "OUTBOUND"));

        // Reset requires a named role.
        Assert.True(await store.ResetAsync(tenant, "paystack", "OUTBOUND", "finance-admin", "manual review"));
        Assert.Equal("ACTIVE", await store.GetStateAsync(tenant, "paystack", "OUTBOUND"));
    }

    [Fact]
    public async Task Reset_requires_named_role()
    {
        var tenant = await SeedTenantAsync();
        var store = new FuseStore(TestConnString());
        await Assert.ThrowsAsync<ArgumentException>(() => store.ResetAsync(tenant, "paystack", "OUTBOUND", "", "reason"));
    }
}
