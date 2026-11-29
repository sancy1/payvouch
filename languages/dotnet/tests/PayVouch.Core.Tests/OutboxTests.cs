using System.Text;
using Npgsql;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using PayVouch.Testing;
using MoneyAmount = PayVouch.Core.Money.Money;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.6-S3-U/I/S: minimal outbox, audit events and operational signals.</summary>
public class OutboxTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private sealed class CrashOnceHandler : IOutboxHandler
    {
        public int Effects;
        public bool Crashed;
        public readonly List<string> EventTypes = new();
        public async Task HandleAsync(OutboxEvent evt, CancellationToken cancellationToken = default)
        {
            if (!Crashed) { Crashed = true; throw new InvalidOperationException("handler crash"); }
            Effects++;
            EventTypes.Add(evt.EventType);
            await Task.CompletedTask;
        }
    }

    private static async Task<(Guid TenantId, Guid OperationId)> SeedAndCompleteAsync()
    {
        var tenantId = Guid.NewGuid();
        var intentId = Guid.NewGuid();
        var operationId = Guid.NewGuid();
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
            "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,'CREATED')", connection))
        {
            o.Parameters.AddWithValue("t", tenantId);
            o.Parameters.AddWithValue("o", operationId);
            o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
            o.Parameters.AddWithValue("i", intentId);
            await o.ExecuteNonQueryAsync();
        }
        var fake = new FakeProvider();
        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var request = new InitiateRequest("req-outbox", MoneyAmount.Of(10000, "NGN"), "payer", "payee", "order-1", ["card"], null);
        await engine.ExecuteAsync(TenantContext.Create(tenantId), operationId, fake, request);
        return (tenantId, operationId);
    }

    [Fact]
    public async Task C010_handler_crash_does_not_lose_the_outcome()
    {
        var (tenantId, operationId) = await SeedAndCompleteAsync();
        var dispatcher = new OutboxDispatcher(TestConnString());
        var handler = new CrashOnceHandler();

        // First dispatch: handler crashes -> nothing marked dispatched.
        await Assert.ThrowsAsync<InvalidOperationException>(() => dispatcher.DispatchPendingAsync(handler, tenantId: tenantId));
        Assert.Equal(0, handler.Effects);

        // Restart: pending events are delivered.
        var delivered = await dispatcher.DispatchPendingAsync(handler, tenantId: tenantId);
        Assert.True(delivered >= 1);
        Assert.Contains("confirmed_success", handler.EventTypes);

        // Duplicates have no second effect.
        var again = await dispatcher.DispatchPendingAsync(handler, tenantId: tenantId);
        Assert.Equal(0, again);
        var effectsAfter = handler.Effects;
        await dispatcher.DispatchPendingAsync(handler, tenantId: tenantId);
        Assert.Equal(effectsAfter, handler.Effects);
    }

    [Fact]
    public async Task Smoke_see_an_event_delivered()
    {
        var (tenantId, _) = await SeedAndCompleteAsync();
        var dispatcher = new OutboxDispatcher(TestConnString());
        var handler = new CrashOnceHandler { Crashed = true }; // skip crash
        var delivered = await dispatcher.DispatchPendingAsync(handler, tenantId: tenantId);
        Assert.True(delivered >= 1);
        Assert.Contains("dispatch", handler.EventTypes);
        Assert.Contains("confirmed_success", handler.EventTypes);
    }

    [Fact]
    public async Task Operational_signals_unknown_age_duplicates_and_webhook_lag()
    {
        // Unknown operation for age signal.
        var fake = new FakeProvider();
        fake.Script("req-sig", FakeBehaviour.LoseResponse);
        var tenantId = Guid.NewGuid();
        var intentId = Guid.NewGuid();
        var operationId = Guid.NewGuid();
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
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
                "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,'CREATED')", connection))
            {
                o.Parameters.AddWithValue("t", tenantId);
                o.Parameters.AddWithValue("o", operationId);
                o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
                o.Parameters.AddWithValue("i", intentId);
                await o.ExecuteNonQueryAsync();
            }
        }
        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var request = new InitiateRequest("req-sig", MoneyAmount.Of(10000, "NGN"), "payer", "payee", "order-1", ["card"], null);
        await engine.ExecuteAsync(TenantContext.Create(tenantId), operationId, fake, request);

        // Duplicate webhook for duplicate count + lag.
        var verifier = new FakeWebhookVerifier("test-webhook-secret");
        var inbox = new WebhookInbox(TestConnString(), new OperationStore(TestConnString()));
        var body = Encoding.UTF8.GetBytes("""{"eventId":"evt-sig","reference":"req-sig"}""");
        var headers = new Dictionary<string, string> { [FakeWebhookVerifier.SignatureHeader] = verifier.Sign(body) };
        await inbox.ReceiveAsync(TenantContext.Create(tenantId), "fake", body, headers, verifier);
        await inbox.ReceiveAsync(TenantContext.Create(tenantId), "fake", body, headers, verifier);

        var signals = await new OperationalSignalSource(TestConnString()).GetAsync();
        Assert.NotNull(signals.OldestUnknownAge);
        Assert.True(signals.OldestUnknownAge >= TimeSpan.Zero);
        Assert.True(signals.DuplicateWebhookCount >= 1);
        Assert.NotNull(signals.WebhookLag);
    }
}
