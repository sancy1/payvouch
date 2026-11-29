using Npgsql;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.9-S2-U/I/S: uncertainty-aware budget, first version.</summary>
public class BudgetTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=10";
    }

    private static async Task<(TenantContext Tenant, Guid BudgetId)> SeedBudgetAsync(long limit = 1000)
    {
        var tenantId = Guid.NewGuid();
        var budgetId = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using (var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection))
        {
            t.Parameters.AddWithValue("t", tenantId);
            await t.ExecuteNonQueryAsync();
        }
        var store = new BudgetStore(TestConnString());
        await store.CreateBudgetAsync(TenantContext.Create(tenantId), budgetId, limit, "NGN", TimeSpan.FromHours(1));
        return (TenantContext.Create(tenantId), budgetId);
    }

    private static async Task<Guid> SeedOperationAsync(TenantContext tenant)
    {
        var operationId = Guid.NewGuid();
        var intentId = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using (var i = new NpgsqlCommand(
            "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) VALUES (@t,@i,1,1,'NGN','{}',decode(repeat('00',32),'hex'),1)", connection))
        {
            i.Parameters.AddWithValue("t", tenant.TenantId);
            i.Parameters.AddWithValue("i", intentId);
            await i.ExecuteNonQueryAsync();
        }
        await using (var o = new NpgsqlCommand(
            "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,'CREATED')", connection))
        {
            o.Parameters.AddWithValue("t", tenant.TenantId);
            o.Parameters.AddWithValue("o", operationId);
            o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
            o.Parameters.AddWithValue("i", intentId);
            await o.ExecuteNonQueryAsync();
        }
        return operationId;
    }

    [Fact]
    public async Task Concurrent_reservations_never_exceed_limit()
    {
        var (tenant, budgetId) = await SeedBudgetAsync(1000);
        var store = new BudgetStore(TestConnString());
        var tasks = Enumerable.Range(0, 100).Select(async _ =>
        {
            var opId = await SeedOperationAsync(tenant);
            return await store.ReserveAsync(tenant, budgetId, opId, 100);
        }).ToList();
        var results = await Task.WhenAll(tasks);
        Assert.Equal(10, results.Count(r => r is not null));
        Assert.Equal(0, await store.GetRemainingAsync(tenant, budgetId));
    }

    [Fact]
    public async Task Unknown_keeps_consuming_limit()
    {
        var (tenant, budgetId) = await SeedBudgetAsync(1000);
        var store = new BudgetStore(TestConnString());
        var opId = await SeedOperationAsync(tenant);
        var reservationId = await store.ReserveAsync(tenant, budgetId, opId, 1000);
        Assert.NotNull(reservationId);

        // Timeout â†’ UNKNOWN. Still consumes the limit.
        await store.MarkUnknownAsync(tenant, reservationId!.Value);
        Assert.Equal(0, await store.GetRemainingAsync(tenant, budgetId));

        // A new reservation fails.
        var opId2 = await SeedOperationAsync(tenant);
        Assert.Null(await store.ReserveAsync(tenant, budgetId, opId2, 1));
    }

    [Fact]
    public async Task Exhaust_small_budget_smoke()
    {
        var (tenant, budgetId) = await SeedBudgetAsync(100);
        var store = new BudgetStore(TestConnString());
        var opId = await SeedOperationAsync(tenant);
        var reservationId = await store.ReserveAsync(tenant, budgetId, opId, 100);
        Assert.NotNull(reservationId);
        Assert.Equal(0, await store.GetRemainingAsync(tenant, budgetId));

        // Release with proof frees the budget.
        Assert.True(await store.ReleaseAsync(tenant, reservationId!.Value, "provider confirmed rejection"));
        Assert.Equal(100, await store.GetRemainingAsync(tenant, budgetId));
    }

    [Fact]
    public async Task Release_requires_proof()
    {
        var (tenant, budgetId) = await SeedBudgetAsync(100);
        var store = new BudgetStore(TestConnString());
        var opId = await SeedOperationAsync(tenant);
        var reservationId = await store.ReserveAsync(tenant, budgetId, opId, 100);
        Assert.NotNull(reservationId);
        await Assert.ThrowsAsync<ArgumentException>(() => store.ReleaseAsync(tenant, reservationId!.Value, ""));
    }
}
