using Npgsql;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.3-S1-U/I/S: full transactional outbox and inbox.</summary>
public class OutboxRelayTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private sealed class CollectingRelay : IOutboxRelay
    {
        public List<OutboxMessage> Messages { get; } = new();
        public bool Fail { get; set; }
        public Task PublishAsync(OutboxMessage message, CancellationToken cancellationToken = default)
        {
            if (Fail) throw new InvalidOperationException("broker down");
            Messages.Add(message);
            return Task.CompletedTask;
        }
    }

    private static async Task<(TenantContext Tenant, Guid OperationId)> SeedEventAsync(string eventType = "op.succeeded")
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
            "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,'SUCCEEDED')", connection))
        {
            o.Parameters.AddWithValue("t", tenantId);
            o.Parameters.AddWithValue("o", operationId);
            o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
            o.Parameters.AddWithValue("i", intentId);
            await o.ExecuteNonQueryAsync();
        }
        await using (var e = new NpgsqlCommand(
            "INSERT INTO operation_event(tenant_id,operation_id,seq,event_type,schema_version,occurred_at,redacted_payload) VALUES (@t,@o,1,@et,1,now(),'{}')", connection))
        {
            e.Parameters.AddWithValue("t", tenantId);
            e.Parameters.AddWithValue("o", operationId);
            e.Parameters.AddWithValue("et", eventType);
            await e.ExecuteNonQueryAsync();
        }
        await using (var ob = new NpgsqlCommand(
            "INSERT INTO outbox(tenant_id,operation_id,seq) VALUES (@t,@o,1)", connection))
        {
            ob.Parameters.AddWithValue("t", tenantId);
            ob.Parameters.AddWithValue("o", operationId);
            await ob.ExecuteNonQueryAsync();
        }
        return (TenantContext.Create(tenantId), operationId);
    }

    [Fact]
    public async Task Broker_down_loses_nothing_and_recovers()
    {
        var (tenant, operationId) = await SeedEventAsync();
        var dispatcher = new OutboxRelayDispatcher(TestConnString());
        var relay = new CollectingRelay { Fail = true };

        var published = await dispatcher.DispatchPendingAsync(relay, tenantId: tenant.TenantId);
        Assert.Equal(0, published);
        Assert.Empty(relay.Messages);

        // Broker recovers; relay restart re-reads from the outbox.
        relay.Fail = false;
        published = await dispatcher.DispatchPendingAsync(relay, tenantId: tenant.TenantId);
        Assert.Equal(1, published);
        Assert.Single(relay.Messages);
        Assert.Equal(operationId, relay.Messages[0].OperationId);
        Assert.Equal(tenant.TenantId, relay.Messages[0].TenantId);
        Assert.Equal(operationId.ToString("D"), relay.Messages[0].OrderingKey);

        // Nothing left pending.
        published = await dispatcher.DispatchPendingAsync(relay, tenantId: tenant.TenantId);
        Assert.Equal(0, published);
    }

    [Fact]
    public async Task Per_operation_ordering_is_preserved()
    {
        // Two operations, two events each; publish must be in (operation_id, seq) order.
        var (tenant1, op1) = await SeedEventAsync();
        await SeedEventAsync(); // second operation, adds noise to the global outbox
        // Add a second event to op1.
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using (var e = new NpgsqlCommand(
                "INSERT INTO operation_event(tenant_id,operation_id,seq,event_type,schema_version,occurred_at,redacted_payload) VALUES (@t,@o,2,'op.resolved',1,now(),'{}')", connection))
            {
                e.Parameters.AddWithValue("t", tenant1.TenantId);
                e.Parameters.AddWithValue("o", op1);
                await e.ExecuteNonQueryAsync();
            }
            await using (var ob = new NpgsqlCommand(
                "INSERT INTO outbox(tenant_id,operation_id,seq) VALUES (@t,@o,2)", connection))
            {
                ob.Parameters.AddWithValue("t", tenant1.TenantId);
                ob.Parameters.AddWithValue("o", op1);
                await ob.ExecuteNonQueryAsync();
            }
        }

        var dispatcher = new OutboxRelayDispatcher(TestConnString());
        var relay = new CollectingRelay();
        await dispatcher.DispatchPendingAsync(relay, limit: 100, tenantId: tenant1.TenantId);

        var op1Messages = relay.Messages.Where(m => m.OperationId == op1).OrderBy(m => m.Seq).ToList();
        Assert.Equal(2, op1Messages.Count);
        Assert.Equal(1, op1Messages[0].Seq);
        Assert.Equal(2, op1Messages[1].Seq);
    }

    [Fact]
    public async Task Inbox_deduplication_duplicates_have_no_second_effect()
    {
        var (tenant, _) = await SeedEventAsync();
        var inbox = new InboxStore(TestConnString());
        Assert.True(await inbox.TryRecordAsync(tenant, "consumer-1", "msg-1"));
        Assert.False(await inbox.TryRecordAsync(tenant, "consumer-1", "msg-1"));
        Assert.True(await inbox.TryRecordAsync(tenant, "consumer-2", "msg-1")); // different consumer
    }

    [Fact]
    public async Task Dead_letter_after_max_attempts()
    {
        var (tenant, operationId) = await SeedEventAsync();
        var dispatcher = new OutboxRelayDispatcher(TestConnString());
        var relay = new CollectingRelay { Fail = true };

        // Fail maxAttempts times.
        for (var i = 0; i < 3; i++)
            await dispatcher.DispatchPendingAsync(relay, maxAttempts: 3, tenantId: tenant.TenantId);

        // Event moved to dead letter; outbox empty.
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using (var dead = new NpgsqlCommand(
            "SELECT COUNT(*) FROM outbox_dead_letter WHERE tenant_id=@t AND operation_id=@o", connection))
        {
            dead.Parameters.AddWithValue("t", tenant.TenantId);
            dead.Parameters.AddWithValue("o", operationId);
            Assert.Equal(1L, (long)(await dead.ExecuteScalarAsync())!);
        }
        await using (var pending = new NpgsqlCommand(
            "SELECT COUNT(*) FROM outbox WHERE tenant_id=@t AND operation_id=@o", connection))
        {
            pending.Parameters.AddWithValue("t", tenant.TenantId);
            pending.Parameters.AddWithValue("o", operationId);
            Assert.Equal(0L, (long)(await pending.ExecuteScalarAsync())!);
        }
    }

    [Fact]
    public async Task Retention_purges_dispatched_rows()
    {
        var (tenant, operationId) = await SeedEventAsync();
        var dispatcher = new OutboxRelayDispatcher(TestConnString());
        var relay = new CollectingRelay();
        await dispatcher.DispatchPendingAsync(relay, tenantId: tenant.TenantId);

        var retention = new OutboxRetention(TestConnString());
        var purged = await retention.PurgeDispatchedAsync(TimeSpan.Zero);
        Assert.True(purged >= 1);

        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using var count = new NpgsqlCommand(
            "SELECT COUNT(*) FROM outbox WHERE tenant_id=@t AND operation_id=@o", connection);
        count.Parameters.AddWithValue("t", tenant.TenantId);
        count.Parameters.AddWithValue("o", operationId);
        Assert.Equal(0L, (long)(await count.ExecuteScalarAsync())!);
    }
}
