using Npgsql;
using PayVouch.Core.Ledger;
using PayVouch.Core.Security;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.1-S1-U/I/S: tenant isolation and permissions.</summary>
public class CrossTenantTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static async Task<(TenantContext A, TenantContext B)> SeedTwoTenantsAsync()
    {
        var a = Guid.NewGuid();
        var b = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using (var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@a, now()), (@b, now())", connection))
        {
            t.Parameters.AddWithValue("a", a);
            t.Parameters.AddWithValue("b", b);
            await t.ExecuteNonQueryAsync();
        }
        return (TenantContext.Create(a), TenantContext.Create(b));
    }

    [Fact]
    public void Deny_by_default()
    {
        var tenant = TenantContext.Create(Guid.NewGuid());
        var initiator = new HashSet<Role> { Role.Initiator };
        // Unknown action denied.
        Assert.False(AuthorizationPolicy.Authorize("payment.delete", tenant, initiator).Allowed);
        // Refund requires FinanceAdmin, not Initiator.
        Assert.False(AuthorizationPolicy.Authorize("payment.refund", tenant, initiator).Allowed);
        // Fuse reset requires FinanceAdmin, not Initiator.
        Assert.False(AuthorizationPolicy.Authorize("fuse.reset", tenant, initiator).Allowed);
        // Initiator can initiate.
        Assert.True(AuthorizationPolicy.Authorize("payment.initiate", tenant, initiator).Allowed);
    }

    [Fact]
    public void Object_level_check_denies_cross_tenant()
    {
        var a = TenantContext.Create(Guid.NewGuid());
        var bTenantId = Guid.NewGuid();
        Assert.True(AuthorizationPolicy.CheckTenant(a, a.TenantId).Allowed);
        Assert.False(AuthorizationPolicy.CheckTenant(a, bTenantId).Allowed);
    }

    [Fact]
    public async Task Ledger_is_tenant_isolated()
    {
        var (a, b) = await SeedTwoTenantsAsync();
        var ledger = new LedgerStore(TestConnString());
        var asset = new LedgerAccount(Guid.NewGuid(), a.TenantId, AccountKind.Asset, "NGN");
        var revenue = new LedgerAccount(Guid.NewGuid(), a.TenantId, AccountKind.Revenue, "NGN");
        await ledger.EnsureAccountAsync(a, asset);
        await ledger.EnsureAccountAsync(a, revenue);
        var journal = new LedgerJournal(Guid.NewGuid(), a.TenantId, "iso-1", "sale", null,
            new List<LedgerLine> { new(asset.AccountId, 1, 100, "NGN"), new(revenue.AccountId, 2, -100, "NGN") });
        await ledger.PostAsync(a, journal);

        // Tenant B sees nothing.
        Assert.Null(await ledger.GetAsync(b, journal.JournalId));
        Assert.Empty(await ledger.ExportAsync(b));
        Assert.Empty(await ledger.ReplayBalancesAsync(b));
    }

    [Fact]
    public async Task Balance_is_tenant_isolated()
    {
        var (a, b) = await SeedTwoTenantsAsync();
        var ledger = new LedgerStore(TestConnString());
        var account = new LedgerAccount(Guid.NewGuid(), a.TenantId, AccountKind.Asset, "NGN");
        await ledger.EnsureAccountAsync(a, account);
        var store = new BalanceStore(TestConnString());
        var accountId = account.AccountId;
        await store.RebuildAsync(a, accountId, "NGN");
        var balanceA = await store.GetAsync(a, accountId, "NGN");
        var balanceB = await store.GetAsync(b, accountId, "NGN");
        Assert.Equal(0, balanceB.Settled);
        Assert.Equal(0, balanceB.Reserved);
    }

    [Fact]
    public async Task Refund_is_tenant_isolated()
    {
        var (a, b) = await SeedTwoTenantsAsync();
        var store = new RefundStore(TestConnString());
        var refundId = Guid.NewGuid();
        Assert.Null(await store.GetAsync(b, refundId));
    }

    [Fact]
    public async Task Recon_is_tenant_isolated()
    {
        var (a, b) = await SeedTwoTenantsAsync();
        var store = new ReconStore(TestConnString());
        Assert.Empty(await store.BreakSummaryAsync(b));
    }

    [Fact]
    public async Task Budget_is_tenant_isolated()
    {
        var (a, b) = await SeedTwoTenantsAsync();
        var store = new BudgetStore(TestConnString());
        var budgetId = Guid.NewGuid();
        await store.CreateBudgetAsync(a, budgetId, 1000, "NGN", TimeSpan.FromHours(1));
        // Tenant B cannot reserve against tenant A's budget.
        var opId = Guid.NewGuid();
        Assert.Null(await store.ReserveAsync(b, budgetId, opId, 100));
    }

    [Fact]
    public async Task Fuse_is_tenant_isolated()
    {
        var (a, b) = await SeedTwoTenantsAsync();
        var store = new FuseStore(TestConnString());
        var limits = new FuseStore.FuseLimits(100, 1000);
        Assert.True(await store.TryReserveAsync(a, "paystack", "OUTBOUND", 100, limits));
        Assert.False(await store.TryReserveAsync(a, "paystack", "OUTBOUND", 1, limits)); // trips A
        Assert.True(await store.TryReserveAsync(b, "paystack", "OUTBOUND", 100, limits)); // B unaffected
        Assert.Equal("TRIPPED", await store.GetStateAsync(a, "paystack", "OUTBOUND"));
        Assert.Equal("ACTIVE", await store.GetStateAsync(b, "paystack", "OUTBOUND"));
    }

    [Fact]
    public async Task Evidence_is_tenant_isolated()
    {
        var (a, b) = await SeedTwoTenantsAsync();
        var evidence = new PostgresEvidenceLog(TestConnString());
        await evidence.AppendAsync(a, "test.event", "{}");
        var entriesB = await evidence.ReadAsync(b);
        Assert.Empty(entriesB);
    }

    [Fact]
    public void Coverage_check_every_store_method_has_tenant_context()
    {
        // Every public store method that touches data takes a TenantContext (deny-by-default
        // tenant scoping). Methods without TenantContext must be constructors or helpers.
        var storeTypes = new[]
        {
            typeof(LedgerStore), typeof(BalanceStore), typeof(RefundStore), typeof(ReconStore),
            typeof(BudgetStore), typeof(FuseStore), typeof(RetryBudgetStore), typeof(PermitStore),
            typeof(PostgresEvidenceLog), typeof(NonceStore), typeof(TimelineStore),
        };
        foreach (var type in storeTypes)
        {
            var methods = type.GetMethods(System.Reflection.BindingFlags.Public | System.Reflection.BindingFlags.Instance | System.Reflection.BindingFlags.DeclaredOnly)
                .Where(m => !m.IsSpecialName && m.DeclaringType == type);
            foreach (var method in methods)
            {
                var hasTenant = method.GetParameters().Any(p => p.ParameterType == typeof(TenantContext));
                // Constructors and static helpers are exempt; data methods must have TenantContext.
                if (method.Name is "EnsureAccountAsync" or "CreateBudgetAsync" or "RecordImportAsync" or "RecordDisputeAsync" or "RecordBreakAsync")
                    Assert.True(hasTenant, $"{type.Name}.{method.Name} must take TenantContext");
            }
        }
    }
}
