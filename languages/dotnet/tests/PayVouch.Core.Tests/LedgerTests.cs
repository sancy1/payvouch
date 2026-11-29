using Npgsql;
using PayVouch.Core.Ledger;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.4-S1-U/I/S: double-entry append-only ledger.</summary>
public class LedgerTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static async Task<(TenantContext Tenant, LedgerAccount Asset, LedgerAccount Revenue)> SeedAsync()
    {
        var tenantId = Guid.NewGuid();
        var asset = new LedgerAccount(Guid.NewGuid(), tenantId, AccountKind.Asset, "NGN");
        var revenue = new LedgerAccount(Guid.NewGuid(), tenantId, AccountKind.Revenue, "NGN");
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using (var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection))
        {
            t.Parameters.AddWithValue("t", tenantId);
            await t.ExecuteNonQueryAsync();
        }
        var store = new LedgerStore(TestConnString());
        var tenant = TenantContext.Create(tenantId);
        await store.EnsureAccountAsync(tenant, asset);
        await store.EnsureAccountAsync(tenant, revenue);
        return (tenant, asset, revenue);
    }

    [Fact]
    public async Task Post_and_reverse_smoke()
    {
        var (tenant, asset, revenue) = await SeedAsync();
        var store = new LedgerStore(TestConnString());
        var journal = new LedgerJournal(Guid.NewGuid(), tenant.TenantId, "evt-1", "sale", null,
            new List<LedgerLine>
            {
                new(asset.AccountId, 1, 10000, "NGN"),
                new(revenue.AccountId, 2, -10000, "NGN"),
            });
        await store.PostAsync(tenant, journal);

        var reversalId = await store.ReverseAsync(tenant, journal.JournalId, "evt-1-reversal");
        var reversal = await store.GetAsync(tenant, reversalId);
        Assert.NotNull(reversal);
        Assert.Equal(journal.JournalId, reversal!.ReversalOf);
        Assert.Equal(-10000, reversal.Lines[0].AmountMinor);

        var balances = await store.ReplayBalancesAsync(tenant);
        Assert.Equal(0, balances[(asset.AccountId, "NGN")]);
        Assert.Equal(0, balances[(revenue.AccountId, "NGN")]);
    }

    [Fact]
    public async Task Unbalanced_posting_is_rejected()
    {
        var (tenant, asset, revenue) = await SeedAsync();
        var store = new LedgerStore(TestConnString());
        var journal = new LedgerJournal(Guid.NewGuid(), tenant.TenantId, "evt-unbalanced", "bad", null,
            new List<LedgerLine>
            {
                new(asset.AccountId, 1, 10000, "NGN"),
                new(revenue.AccountId, 2, -5000, "NGN"),
            });
        await Assert.ThrowsAsync<PostgresException>(() => store.PostAsync(tenant, journal));
    }

    [Fact]
    public async Task Duplicate_business_event_id_is_rejected()
    {
        var (tenant, asset, revenue) = await SeedAsync();
        var store = new LedgerStore(TestConnString());
        LedgerJournal Make() => new(Guid.NewGuid(), tenant.TenantId, "evt-dup", "sale", null,
            new List<LedgerLine>
            {
                new(asset.AccountId, 1, 100, "NGN"),
                new(revenue.AccountId, 2, -100, "NGN"),
            });
        await store.PostAsync(tenant, Make());
        await Assert.ThrowsAsync<PostgresException>(() => store.PostAsync(tenant, Make()));
    }

    [Fact]
    public async Task Replay_reproduces_balances()
    {
        var (tenant, asset, revenue) = await SeedAsync();
        var store = new LedgerStore(TestConnString());
        for (var i = 0; i < 10; i++)
        {
            await store.PostAsync(tenant, new LedgerJournal(Guid.NewGuid(), tenant.TenantId, $"evt-{i}", "sale", null,
                new List<LedgerLine>
                {
                    new(asset.AccountId, 1, 100 + i, "NGN"),
                    new(revenue.AccountId, 2, -(100 + i), "NGN"),
                }));
        }
        var balances = await store.ReplayBalancesAsync(tenant);
        Assert.Equal(10 * 100 + 45, balances[(asset.AccountId, "NGN")]);
        Assert.Equal(-(10 * 100 + 45), balances[(revenue.AccountId, "NGN")]);
    }

    [Fact]
    public async Task Export_returns_all_journals()
    {
        var (tenant, asset, revenue) = await SeedAsync();
        var store = new LedgerStore(TestConnString());
        await store.PostAsync(tenant, new LedgerJournal(Guid.NewGuid(), tenant.TenantId, "evt-a", "a", null,
            new List<LedgerLine> { new(asset.AccountId, 1, 100, "NGN"), new(revenue.AccountId, 2, -100, "NGN") }));
        await store.PostAsync(tenant, new LedgerJournal(Guid.NewGuid(), tenant.TenantId, "evt-b", "b", null,
            new List<LedgerLine> { new(asset.AccountId, 1, 200, "NGN"), new(revenue.AccountId, 2, -200, "NGN") }));
        var export = await store.ExportAsync(tenant);
        Assert.Equal(2, export.Count);
        Assert.All(export, j => Assert.Equal(2, j.Lines.Count));
    }

    [Fact]
    public async Task Runtime_role_cannot_update_or_delete()
    {
        // The runtime role has INSERT and SELECT only on ledger tables (migration 0010).
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using var check = new NpgsqlCommand(
            """
            SELECT privilege_type FROM information_schema.role_table_grants
            WHERE table_name='ledger_journal' AND grantee='payvouch_runtime'
            """, connection);
        var privileges = new List<string>();
        await using var reader = await check.ExecuteReaderAsync();
        while (await reader.ReadAsync()) privileges.Add(reader.GetString(0));
        Assert.Contains("INSERT", privileges);
        Assert.Contains("SELECT", privileges);
        Assert.DoesNotContain("UPDATE", privileges);
        Assert.DoesNotContain("DELETE", privileges);
    }
}
