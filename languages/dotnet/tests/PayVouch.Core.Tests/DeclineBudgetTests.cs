using Npgsql;
using PayVouch.Core.Declines;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.3-S3-U/I/S: decline classification and retry budgets.</summary>
public class DeclineBudgetTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    [Fact]
    public void Hard_declines_never_retried()
    {
        foreach (var code in new[] { "fraud", "invalid_account", "do_not_honor", "lost_card" })
        {
            var d = DeclineClassifier.Classify(code, null);
            Assert.Equal(DeclineClass.Hard, d.Class);
            Assert.False(d.MayRetry);
        }
    }

    [Fact]
    public void Soft_and_unknown_are_retryable_but_unknown_is_not_soft()
    {
        var soft = DeclineClassifier.Classify("insufficient_funds", null);
        Assert.Equal(DeclineClass.Soft, soft.Class);
        Assert.True(soft.MayRetry);

        var unknown = DeclineClassifier.Classify("some_new_code", null);
        Assert.Equal(DeclineClass.Unknown, unknown.Class);
        Assert.NotEqual(DeclineClass.Soft, unknown.Class);
        Assert.True(unknown.MayRetry); // treated as soft per errors.csv, audited as Unknown
    }

    [Fact]
    public void Authentication_required_needs_customer_action()
    {
        var d = DeclineClassifier.Classify("3ds_required", null);
        Assert.Equal(DeclineClass.AuthenticationRequired, d.Class);
        Assert.False(d.MayRetry);
    }

    private static async Task<(TenantContext Tenant, Guid OperationId)> SeedAsync()
    {
        var tenantId = Guid.NewGuid();
        var operationId = Guid.NewGuid();
        var intentId = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using (var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection))
        {
            t.Parameters.AddWithValue("t", tenantId);
            await t.ExecuteNonQueryAsync();
        }
        await using (var i = new NpgsqlCommand(
            "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) VALUES (@t,@i,1,10000,'NGN','{}',decode(repeat('00',32),'hex'),1)", connection))
        {
            i.Parameters.AddWithValue("t", tenantId);
            i.Parameters.AddWithValue("i", intentId);
            await i.ExecuteNonQueryAsync();
        }
        await using (var o = new NpgsqlCommand(
            "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,'REJECTED')", connection))
        {
            o.Parameters.AddWithValue("t", tenantId);
            o.Parameters.AddWithValue("o", operationId);
            o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
            o.Parameters.AddWithValue("i", intentId);
            await o.ExecuteNonQueryAsync();
        }
        return (TenantContext.Create(tenantId), operationId);
    }

    [Fact]
    public async Task Budget_never_exceeded_under_concurrency()
    {
        var (tenant, operationId) = await SeedAsync();
        var store = new RetryBudgetStore(TestConnString());
        var tasks = Enumerable.Range(0, 100).Select(_ => Task.Run(() =>
            store.TryConsumeAsync(tenant, operationId, maxAttempts: 3))).ToList();
        var results = await Task.WhenAll(tasks);
        Assert.Equal(3, results.Count(r => r));
        Assert.Equal(97, results.Count(r => !r));
    }

    [Fact]
    public async Task Hard_decline_decision_never_consumes_budget()
    {
        var (tenant, operationId) = await SeedAsync();
        var store = new RetryBudgetStore(TestConnString());
        var decision = await store.DecideAsync(tenant, operationId, "fraud", null);
        Assert.False(decision.MayRetry);
        Assert.Equal(DeclineClass.Hard, decision.Classification.Class);

        // Budget untouched: a soft decline can still consume.
        var soft = await store.DecideAsync(tenant, operationId, "insufficient_funds", null);
        Assert.True(soft.MayRetry);
    }

    [Fact]
    public async Task One_scheduled_retry_smoke()
    {
        var (tenant, operationId) = await SeedAsync();
        var store = new RetryBudgetStore(TestConnString());
        var first = await store.DecideAsync(tenant, operationId, "insufficient_funds", null, maxAttempts: 2);
        Assert.True(first.MayRetry);
        var second = await store.DecideAsync(tenant, operationId, "insufficient_funds", null, maxAttempts: 2);
        Assert.True(second.MayRetry);
        var third = await store.DecideAsync(tenant, operationId, "insufficient_funds", null, maxAttempts: 2);
        Assert.False(third.MayRetry); // budget exhausted
    }
}
