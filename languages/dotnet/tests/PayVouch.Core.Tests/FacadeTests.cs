using System.Reflection;
using Npgsql;
using PayVouch.Core.Execution;
using PayVouch.Core.Idempotency;
using PayVouch.Core.Intents;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;
using PayVouch.Providers;
using PayVouch.Storage.PostgreSql;
using PayVouch.Testing;
using MoneyAmount = PayVouch.Core.Money.Money;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.6-S4-U/I/S: C# facade, ASP.NET Core integration and sample shop.</summary>
public class FacadeTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=10";
    }

    [Fact]
    public void Facade_has_no_refund_retry_or_state_setters()
    {
        var methods = typeof(PayVouchFacade).GetMethods(BindingFlags.Public | BindingFlags.Instance | BindingFlags.Static)
            .Select(m => m.Name).ToList();
        Assert.DoesNotContain(methods, m => m.Contains("Refund", StringComparison.OrdinalIgnoreCase));
        Assert.DoesNotContain(methods, m => m.Contains("Retry", StringComparison.OrdinalIgnoreCase));
        Assert.DoesNotContain(methods, m => m.Contains("Set", StringComparison.OrdinalIgnoreCase));
        Assert.Contains("ChargeAsync", methods);
        Assert.Contains("GetStatusAsync", methods);
        Assert.Contains("ResolveAsync", methods);
    }

    [Fact]
    public async Task Sample_end_to_end_with_fake_and_test_mode()
    {
        using var server = new FakeProviderServer();
        server.Start();
        var adapter = new ReferenceProviderAdapter(server.BaseUrl, new StaticSecretSource(("webhook-secret", "test-webhook-secret")));
        var facade = new PayVouchFacade(TestConnString());
        var tenantId = Guid.NewGuid();
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection);
            t.Parameters.AddWithValue("t", tenantId);
            await t.ExecuteNonQueryAsync();
        }
        var tenant = TenantContext.Create(tenantId);

        var intent = PaymentIntent.Create(tenantId, MoneyAmount.Of(10000, "NGN"), "payer-1", "shop-1", "order-42", ["card"]);
        var result = await facade.ChargeAsync(tenant, "order-42", intent, adapter);
        Assert.Equal(OutcomeKind.Succeeded, result.Outcome);
        Assert.StartsWith("pv-", result.PublicRef);

        // Same idempotency key + same intent -> replay, same public ref.
        var replay = await facade.ChargeAsync(tenant, "order-42", intent, adapter);
        Assert.Equal(result.PublicRef, replay.PublicRef);
        Assert.Equal(result.OperationId, replay.OperationId);

        // Status read.
        var status = await facade.GetStatusAsync(tenant, result.PublicRef);
        Assert.NotNull(status);
        Assert.Equal("SUCCEEDED", status!.State.ToString().ToUpperInvariant());
    }

    [Fact]
    public async Task Replay_with_new_intent_id_returns_same_operation()
    {
        // Regression 2026-11-29: the HTTP layer creates a fresh PaymentIntent (new intentId)
        // per request. Fingerprint must ignore generated ids or every resubmit 422s.
        using var server = new FakeProviderServer();
        server.Start();
        var adapter = new ReferenceProviderAdapter(server.BaseUrl, new StaticSecretSource(("webhook-secret", "test-webhook-secret")));
        var facade = new PayVouchFacade(TestConnString());
        var tenantId = Guid.NewGuid();
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection);
            t.Parameters.AddWithValue("t", tenantId);
            await t.ExecuteNonQueryAsync();
        }
        var tenant = TenantContext.Create(tenantId);

        var first = await facade.ChargeAsync(tenant, "order-replay", PaymentIntent.Create(
            tenantId, MoneyAmount.Of(10000, "NGN"), "payer-1", "shop-1", "order-replay", ["card"]), adapter);
        var second = await facade.ChargeAsync(tenant, "order-replay", PaymentIntent.Create(
            tenantId, MoneyAmount.Of(10000, "NGN"), "payer-1", "shop-1", "order-replay", ["card"]), adapter);

        Assert.Equal(first.PublicRef, second.PublicRef);
        Assert.Equal(first.OperationId, second.OperationId);
    }

    [Fact]
    public async Task Same_key_different_intent_is_refused()
    {
        using var server = new FakeProviderServer();
        server.Start();
        var adapter = new ReferenceProviderAdapter(server.BaseUrl, new StaticSecretSource(("webhook-secret", "test-webhook-secret")));
        var facade = new PayVouchFacade(TestConnString());
        var tenantId = Guid.NewGuid();
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection);
            t.Parameters.AddWithValue("t", tenantId);
            await t.ExecuteNonQueryAsync();
        }
        var tenant = TenantContext.Create(tenantId);

        var intent1 = PaymentIntent.Create(tenantId, MoneyAmount.Of(10000, "NGN"), "payer-1", "shop-1", "order-1", ["card"]);
        await facade.ChargeAsync(tenant, "order-1", intent1, adapter);

        var intent2 = PaymentIntent.Create(tenantId, MoneyAmount.Of(20000, "NGN"), "payer-1", "shop-1", "order-2", ["card"]);
        await Assert.ThrowsAsync<IdempotencyMismatchException>(() => facade.ChargeAsync(tenant, "order-1", intent2, adapter));
    }
}
