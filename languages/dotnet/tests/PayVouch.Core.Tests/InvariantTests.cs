using Npgsql;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.7-S1-U/I/S: financial invariant engine.</summary>
public class InvariantTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static async Task<(TenantContext Tenant, Guid OperationId)> SeedCapturedAsync(long amount = 1000)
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

    private static async Task SeedRefundAsync(TenantContext tenant, Guid originalOp, long amount, string state)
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
            "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,'SUCCEEDED')", connection))
        {
            o.Parameters.AddWithValue("t", tenant.TenantId);
            o.Parameters.AddWithValue("o", refundOpId);
            o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
            o.Parameters.AddWithValue("i", intentId);
            await o.ExecuteNonQueryAsync();
        }
        await using (var r = new NpgsqlCommand(
            "INSERT INTO refund (tenant_id, refund_id, operation_id, original_operation_id, amount_minor, currency, state) VALUES (@t, @r, @o, @orig, @m, 'NGN', @s)", connection))
        {
            r.Parameters.AddWithValue("t", tenant.TenantId);
            r.Parameters.AddWithValue("r", Guid.NewGuid());
            r.Parameters.AddWithValue("o", refundOpId);
            r.Parameters.AddWithValue("orig", originalOp);
            r.Parameters.AddWithValue("m", amount);
            r.Parameters.AddWithValue("s", state);
            await r.ExecuteNonQueryAsync();
        }
    }

    [Fact]
    public async Task Corrupted_refund_fixture_is_detected()
    {
        var (tenant, originalOp) = await SeedCapturedAsync(1000);
        // Corrupt: two refunds of 600 each on a capture of 1000.
        await SeedRefundAsync(tenant, originalOp, 600, "SUCCEEDED");
        await SeedRefundAsync(tenant, originalOp, 600, "SUCCEEDED");

        var verifier = new InvariantVerifier(TestConnString());
        var opened = await verifier.VerifyAsync(tenant);
        Assert.Equal(1, opened);

        var frozen = await verifier.IsFrozenAsync(tenant, "operation", originalOp);
        Assert.True(frozen);
    }

    [Fact]
    public async Task Negative_balance_fixture_is_detected()
    {
        var (tenant, _) = await SeedCapturedAsync();
        var accountId = Guid.NewGuid();
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using (var a = new NpgsqlCommand(
                "INSERT INTO ledger_account (tenant_id, account_id, kind, currency) VALUES (@t, @a, 'ASSET', 'NGN')", connection))
            {
                a.Parameters.AddWithValue("t", tenant.TenantId);
                a.Parameters.AddWithValue("a", accountId);
                await a.ExecuteNonQueryAsync();
            }
            await using (var p = new NpgsqlCommand(
                "INSERT INTO balance_projection (tenant_id, account_id, currency, settled, pending, reserved) VALUES (@t, @a, 'NGN', 100, 0, 200)", connection))
            {
                p.Parameters.AddWithValue("t", tenant.TenantId);
                p.Parameters.AddWithValue("a", accountId);
                await p.ExecuteNonQueryAsync();
            }
        }

        var verifier = new InvariantVerifier(TestConnString());
        var opened = await verifier.VerifyAsync(tenant);
        Assert.Equal(1, opened);
        Assert.True(await verifier.IsFrozenAsync(tenant, "tenant", null));
    }

    [Fact]
    public async Task Clean_data_opens_no_case()
    {
        var (tenant, _) = await SeedCapturedAsync();
        var verifier = new InvariantVerifier(TestConnString());
        Assert.Equal(0, await verifier.VerifyAsync(tenant));
    }

    [Fact]
    public async Task Unfreeze_is_audited()
    {
        var (tenant, originalOp) = await SeedCapturedAsync(1000);
        await SeedRefundAsync(tenant, originalOp, 600, "SUCCEEDED");
        await SeedRefundAsync(tenant, originalOp, 600, "SUCCEEDED");

        var verifier = new InvariantVerifier(TestConnString());
        await verifier.VerifyAsync(tenant);

        // Find the freeze id.
        Guid freezeId;
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using var command = new NpgsqlCommand(
                "SELECT freeze_id FROM flow_freeze WHERE tenant_id=@t AND state='ACTIVE' LIMIT 1", connection);
            command.Parameters.AddWithValue("t", tenant.TenantId);
            freezeId = (Guid)(await command.ExecuteScalarAsync())!;
        }

        Assert.True(await verifier.UnfreezeAsync(tenant, freezeId, "operator-1"));
        Assert.False(await verifier.IsFrozenAsync(tenant, "operation", originalOp));

        // Unfreeze is audited: lifted_by recorded.
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using var check = new NpgsqlCommand(
                "SELECT lifted_by, state FROM flow_freeze WHERE tenant_id=@t AND freeze_id=@f", connection);
            check.Parameters.AddWithValue("t", tenant.TenantId);
            check.Parameters.AddWithValue("f", freezeId);
            await using var reader = await check.ExecuteReaderAsync();
            await reader.ReadAsync();
            Assert.Equal("operator-1", reader.GetString(0));
            Assert.Equal("LIFTED", reader.GetString(1));
        }
    }
}
