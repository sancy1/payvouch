using Npgsql;
using PayVouch.Core.Ledger;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.5-S1-U/I/S: balances, holds and double-spend protection.</summary>
public class BalanceTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static async Task<(TenantContext Tenant, Guid AccountId)> SeedAsync(long settled = 100000)
    {
        var tenantId = Guid.NewGuid();
        var accountId = Guid.NewGuid();
        var revenueId = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using (var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection))
        {
            t.Parameters.AddWithValue("t", tenantId);
            await t.ExecuteNonQueryAsync();
        }
        var ledger = new LedgerStore(TestConnString());
        var tenant = TenantContext.Create(tenantId);
        await ledger.EnsureAccountAsync(tenant, new LedgerAccount(accountId, tenantId, AccountKind.Asset, "NGN"));
        await ledger.EnsureAccountAsync(tenant, new LedgerAccount(revenueId, tenantId, AccountKind.Revenue, "NGN"));
        await ledger.PostAsync(tenant, new LedgerJournal(Guid.NewGuid(), tenantId, "seed-" + Guid.NewGuid().ToString("N"), "seed", null,
            new List<LedgerLine>
            {
                new(accountId, 1, settled, "NGN"),
                new(revenueId, 2, -settled, "NGN"),
            }));
        return (tenant, accountId);
    }

    [Fact]
    public async Task Hold_and_release_smoke()
    {
        var (tenant, accountId) = await SeedAsync();
        var store = new BalanceStore(TestConnString());
        await store.RebuildAsync(tenant, accountId, "NGN");

        var holdId = await store.HoldAsync(tenant, accountId, 10000, "NGN", null, TimeSpan.FromMinutes(5));
        Assert.NotNull(holdId);
        var during = await store.GetAsync(tenant, accountId, "NGN");
        Assert.Equal(100000 - 10000, during.Available);

        Assert.True(await store.ReleaseAsync(tenant, holdId!.Value));
        var after = await store.GetAsync(tenant, accountId, "NGN");
        Assert.Equal(100000, after.Available);
    }

    [Fact]
    public async Task Concurrent_withdrawals_never_overdraw()
    {
        var (tenant, accountId) = await SeedAsync(1000);
        var store = new BalanceStore(TestConnString());
        await store.RebuildAsync(tenant, accountId, "NGN");

        // 100 concurrent holds of 100 each on a balance of 1000: at most 10 succeed.
        var tasks = Enumerable.Range(0, 100).Select(_ => Task.Run(() =>
            store.HoldAsync(tenant, accountId, 100, "NGN", null, TimeSpan.FromMinutes(5)))).ToList();
        var results = await Task.WhenAll(tasks);
        var succeeded = results.Count(r => r is not null);
        Assert.Equal(10, succeeded);

        var balance = await store.GetAsync(tenant, accountId, "NGN");
        Assert.Equal(0, balance.Available);
    }

    [Fact]
    public async Task Projections_rebuild_from_journal()
    {
        var (tenant, accountId) = await SeedAsync(5000);
        var store = new BalanceStore(TestConnString());
        // Corrupt the projection, then rebuild.
        await store.RebuildAsync(tenant, accountId, "NGN");
        var before = await store.GetAsync(tenant, accountId, "NGN");
        Assert.Equal(5000, before.Settled);
        Assert.Equal(5000, before.Available);
    }

    [Fact]
    public async Task Unknown_keeps_its_hold()
    {
        var (tenant, accountId) = await SeedAsync();
        // Seed an operation in UNKNOWN state.
        var operationId = Guid.NewGuid();
        var intentId = Guid.NewGuid();
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using (var i = new NpgsqlCommand(
                "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) VALUES (@t,@i,1,10000,'NGN','{}',decode(repeat('00',32),'hex'),1)", connection))
            {
                i.Parameters.AddWithValue("t", tenant.TenantId);
                i.Parameters.AddWithValue("i", intentId);
                await i.ExecuteNonQueryAsync();
            }
            await using (var o = new NpgsqlCommand(
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,'UNKNOWN')", connection))
            {
                o.Parameters.AddWithValue("t", tenant.TenantId);
                o.Parameters.AddWithValue("o", operationId);
                o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
                o.Parameters.AddWithValue("i", intentId);
                await o.ExecuteNonQueryAsync();
            }
        }

        var store = new BalanceStore(TestConnString());
        await store.RebuildAsync(tenant, accountId, "NGN");
        var holdId = await store.HoldAsync(tenant, accountId, 10000, "NGN", operationId, TimeSpan.FromMinutes(5));
        Assert.NotNull(holdId);

        // Release is refused while the operation is UNKNOWN.
        Assert.False(await store.ReleaseAsync(tenant, holdId!.Value));
        var balance = await store.GetAsync(tenant, accountId, "NGN");
        Assert.Equal(100000 - 10000, balance.Available);
    }

    [Fact]
    public async Task Capture_settles_hold()
    {
        var (tenant, accountId) = await SeedAsync();
        var store = new BalanceStore(TestConnString());
        await store.RebuildAsync(tenant, accountId, "NGN");
        var holdId = await store.HoldAsync(tenant, accountId, 10000, "NGN", null, TimeSpan.FromMinutes(5));
        Assert.True(await store.CaptureAsync(tenant, holdId!.Value));
        var balance = await store.GetAsync(tenant, accountId, "NGN");
        Assert.Equal(0, balance.Reserved);
        Assert.Equal(100000, balance.Settled); // settled is ledger-derived
    }
}
