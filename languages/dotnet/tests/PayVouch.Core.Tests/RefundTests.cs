using Npgsql;
using PayVouch.Core.Storage;
using PayVouch.Providers;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.6-S1-U/I/S: refunds, reversals and dispute records.</summary>
public class RefundTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static async Task<(TenantContext Tenant, Guid OriginalOperationId)> SeedCapturedAsync(long amount = 100000)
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
            "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) VALUES (@t,@i,1,@m,'NGN','{}',decode(repeat('00',32),'hex'),1)", connection))
        {
            i.Parameters.AddWithValue("t", tenantId);
            i.Parameters.AddWithValue("i", intentId);
            i.Parameters.AddWithValue("m", amount);
            await i.ExecuteNonQueryAsync();
        }
        await using (var o = new NpgsqlCommand(
            "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,'SUCCEEDED')", connection))
        {
            o.Parameters.AddWithValue("t", tenantId);
            o.Parameters.AddWithValue("o", operationId);
            o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
            o.Parameters.AddWithValue("i", intentId);
            await o.ExecuteNonQueryAsync();
        }
        return (TenantContext.Create(tenantId), operationId);
    }

    private static async Task<Guid> SeedRefundOperationAsync(TenantContext tenant)
    {
        var refundOpId = Guid.NewGuid();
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
            o.Parameters.AddWithValue("o", refundOpId);
            o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
            o.Parameters.AddWithValue("i", intentId);
            await o.ExecuteNonQueryAsync();
        }
        return refundOpId;
    }

    [Fact]
    public async Task Partial_refund_smoke()
    {
        var (tenant, originalOp) = await SeedCapturedAsync(100000);
        var refundOp = await SeedRefundOperationAsync(tenant);
        var store = new RefundStore(TestConnString());
        var refundId = await store.ReserveAsync(tenant, refundOp, originalOp, 30000, "NGN");
        Assert.NotNull(refundId);
        await store.MarkAsync(tenant, refundId!.Value, "SUCCEEDED", "fake-refund-1");
        var refund = await store.GetAsync(tenant, refundId.Value);
        Assert.Equal("SUCCEEDED", refund!.State);
        Assert.Equal(30000, refund.AmountMinor);
    }

    [Fact]
    public async Task Concurrent_refunds_never_exceed_captured()
    {
        var (tenant, originalOp) = await SeedCapturedAsync(1000);
        var store = new RefundStore(TestConnString());
        var tasks = Enumerable.Range(0, 100).Select(async _ =>
        {
            var refundOp = await SeedRefundOperationAsync(tenant);
            return await store.ReserveAsync(tenant, refundOp, originalOp, 100, "NGN");
        }).ToList();
        var results = await Task.WhenAll(tasks);
        Assert.Equal(10, results.Count(r => r is not null));
    }

    [Fact]
    public async Task Refund_timeout_is_unknown()
    {
        var (tenant, originalOp) = await SeedCapturedAsync();
        var refundOp = await SeedRefundOperationAsync(tenant);
        var store = new RefundStore(TestConnString());
        var refundId = await store.ReserveAsync(tenant, refundOp, originalOp, 10000, "NGN");
        Assert.NotNull(refundId);

        var adapter = new FakeRefundAdapter { Timeout = true };
        try
        {
            await adapter.RefundAsync(refundId!.Value, originalOp, 10000, "NGN");
        }
        catch (TimeoutException)
        {
            // Timeout is Unknown, never failure.
            await store.MarkAsync(tenant, refundId.Value, "UNKNOWN");
        }
        var refund = await store.GetAsync(tenant, refundId.Value);
        Assert.Equal("UNKNOWN", refund!.State);
    }

    [Fact]
    public void Unsupported_void_is_capability_gap()
    {
        var profile = new PayVouch.Core.Providers.ProviderProfile("fake", 1, false, false,
            new Dictionary<string, PayVouch.Core.Providers.ProfileFact>());
        Assert.Throws<CapabilityGapException>(() => ProviderCapabilityChecks.RequireVoid(profile));
        Assert.Throws<CapabilityGapException>(() => ProviderCapabilityChecks.RequireRefund(profile));
        Assert.Throws<CapabilityGapException>(() => ProviderCapabilityChecks.RequireDispute(profile));
    }

    [Fact]
    public async Task Dispute_record_with_deadline()
    {
        var (tenant, originalOp) = await SeedCapturedAsync();
        var store = new RefundStore(TestConnString());
        var disputeId = await store.RecordDisputeAsync(tenant, Guid.NewGuid(), originalOp, "fake",
            10000, "NGN", "chargeback", DateTimeOffset.UtcNow.AddDays(7));
        Assert.NotEqual(Guid.Empty, disputeId);
    }
}
