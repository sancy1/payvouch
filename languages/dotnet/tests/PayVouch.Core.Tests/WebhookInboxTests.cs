using System.Text;
using Npgsql;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;
using PayVouch.Core.Webhooks;
using PayVouch.Providers;
using PayVouch.Storage.PostgreSql;
using PayVouch.Testing;
using MoneyAmount = PayVouch.Core.Money.Money;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.6-S1-U/I/S: webhook inbox with signature, replay and body controls.</summary>
public class WebhookInboxTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private const string Secret = "test-webhook-secret";
    private static readonly FakeWebhookVerifier Verifier = new(Secret);

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static string ProfilesDir()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "conformance"))) dir = dir.Parent;
        return Path.Combine(dir!.FullName, "conformance", "provider-profiles");
    }

    private static ProviderProfile PaystackProfile() =>
        ProviderProfileLoader.LoadFile(Path.Combine(ProfilesDir(), "paystack", "profile.yaml"));

    private static async Task<(Guid TenantId, Guid OperationId)> SeedUnknownAsync(string reference)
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
        fake.Script(reference, FakeBehaviour.LoseResponse);
        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var request = new InitiateRequest(reference, MoneyAmount.Of(10000, "NGN"), "payer", "payee", "order-1", ["card"], null);
        await engine.ExecuteAsync(TenantContext.Create(tenantId), operationId, fake, request);
        return (tenantId, operationId);
    }

    private static byte[] Body(string eventId, string reference) =>
        Encoding.UTF8.GetBytes($"{{\"eventId\":\"{eventId}\",\"reference\":\"{reference}\",\"type\":\"payment.completed\"}}");

    private static Dictionary<string, string> SignedHeaders(byte[] body) =>
        new() { [FakeWebhookVerifier.SignatureHeader] = Verifier.Sign(body) };

    [Fact]
    public void Signature_vectors_with_test_secret()
    {
        var body = Body("evt-1", "req-1");
        var signature = Verifier.Sign(body);
        Assert.Equal(signature, Verifier.Sign(body)); // deterministic
        Assert.True(Verifier.Verify(body, SignedHeaders(body)));
        Assert.False(Verifier.Verify(body, new Dictionary<string, string> { [FakeWebhookVerifier.SignatureHeader] = "wrong" }));
        Assert.False(Verifier.Verify(body, new Dictionary<string, string>()));
        // Truncated body fails verification.
        Assert.False(Verifier.Verify(body.AsMemory(0, body.Length - 1), SignedHeaders(body)));
    }

    [Fact]
    public async Task C007_forged_webhook_changes_nothing()
    {
        var (tenantId, operationId) = await SeedUnknownAsync("req-c7");
        var inbox = new WebhookInbox(TestConnString(), new OperationStore(TestConnString()));
        var body = Body("evt-c7", "req-c7");
        var receipt = await inbox.ReceiveAsync(TenantContext.Create(tenantId), "fake", body,
            new Dictionary<string, string> { [FakeWebhookVerifier.SignatureHeader] = "forged" }, Verifier);
        Assert.Equal(WebhookReceiptKind.Rejected, receipt.Kind);

        var state = await new OperationStore(TestConnString()).GetOperationStateAsync(TenantContext.Create(tenantId), operationId);
        Assert.Equal("UNKNOWN", state!.ExecutionState);

        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using var count = new NpgsqlCommand(
            "SELECT COUNT(*) FROM webhook_inbox WHERE tenant_id=@t", connection);
        count.Parameters.AddWithValue("t", tenantId);
        Assert.Equal(0L, (long)(await count.ExecuteScalarAsync())!);
    }

    [Fact]
    public async Task C008_duplicate_webhook_has_one_effect()
    {
        var (tenantId, operationId) = await SeedUnknownAsync("req-c8");
        var inbox = new WebhookInbox(TestConnString(), new OperationStore(TestConnString()));
        var tenant = TenantContext.Create(tenantId);
        var body = Body("evt-c8", "req-c8");
        var headers = SignedHeaders(body);

        var fake = new FakeProvider();
        var profile = PaystackProfile();
        for (var i = 0; i < 5; i++)
        {
            var receipt = await inbox.ReceiveAsync(tenant, "fake", body, headers, Verifier);
            Assert.Equal(i == 0 ? WebhookReceiptKind.Stored : WebhookReceiptKind.Duplicate, receipt.Kind);
        }
        var final = await inbox.ProcessAsync(tenant, "fake", "evt-c8", fake, profile);
        Assert.Equal("SUCCEEDED", final);

        var state = await new OperationStore(TestConnString()).GetOperationStateAsync(tenant, operationId);
        Assert.Equal("SUCCEEDED", state!.ExecutionState);

        // Exactly one state change (one confirmed_success event).
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using var count = new NpgsqlCommand(
            "SELECT COUNT(*) FROM operation_event WHERE tenant_id=@t AND operation_id=@o AND event_type='confirmed_success'", connection);
        count.Parameters.AddWithValue("t", tenantId);
        count.Parameters.AddWithValue("o", operationId);
        Assert.Equal(1L, (long)(await count.ExecuteScalarAsync())!);
    }

    [Fact]
    public async Task C009_out_of_order_webhooks_cannot_move_state_backwards()
    {
        var (tenantId, operationId) = await SeedUnknownAsync("req-c9");
        var inbox = new WebhookInbox(TestConnString(), new OperationStore(TestConnString()));
        var tenant = TenantContext.Create(tenantId);
        var fake = new FakeProvider();
        var profile = PaystackProfile();

        var success = Body("evt-c9-success", "req-c9");
        await inbox.ReceiveAsync(tenant, "fake", success, SignedHeaders(success), Verifier);
        await inbox.ProcessAsync(tenant, "fake", "evt-c9-success", fake, profile);

        // Older pending event arrives after success.
        var pending = Body("evt-c9-pending", "req-c9");
        await inbox.ReceiveAsync(tenant, "fake", pending, SignedHeaders(pending), Verifier);
        await inbox.ProcessAsync(tenant, "fake", "evt-c9-pending", fake, profile);

        var state = await new OperationStore(TestConnString()).GetOperationStateAsync(tenant, operationId);
        Assert.Equal("SUCCEEDED", state!.ExecutionState);
    }

    [Fact]
    public async Task Body_size_limit_and_malformed_body()
    {
        var (tenantId, _) = await SeedUnknownAsync("req-size");
        var inbox = new WebhookInbox(TestConnString(), new OperationStore(TestConnString()));
        var tenant = TenantContext.Create(tenantId);

        var big = new byte[WebhookInbox.MaxBodyBytes + 1];
        var bigReceipt = await inbox.ReceiveAsync(tenant, "fake", big, new Dictionary<string, string>(), Verifier);
        Assert.Equal(WebhookReceiptKind.Rejected, bigReceipt.Kind);
        Assert.Equal("body_too_large", bigReceipt.Reason);

        var malformed = Encoding.UTF8.GetBytes("not json");
        var malformedReceipt = await inbox.ReceiveAsync(tenant, "fake", malformed, SignedHeaders(malformed), Verifier);
        Assert.Equal(WebhookReceiptKind.Rejected, malformedReceipt.Kind);
    }

    [Fact]
    public async Task Unknown_operation_is_ignored_not_applied()
    {
        var tenantId = Guid.NewGuid();
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection);
            t.Parameters.AddWithValue("t", tenantId);
            await t.ExecuteNonQueryAsync();
        }
        var inbox = new WebhookInbox(TestConnString(), new OperationStore(TestConnString()));
        var tenant = TenantContext.Create(tenantId);
        var body = Body("evt-orphan", "req-nonexistent");
        await inbox.ReceiveAsync(tenant, "fake", body, SignedHeaders(body), Verifier);
        var result = await inbox.ProcessAsync(tenant, "fake", "evt-orphan", new FakeProvider(), PaystackProfile());
        Assert.Equal("IGNORED", result);
    }
}
