using System.Text;
using Npgsql;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;
using PayVouch.Providers;
using PayVouch.Storage.PostgreSql;
using PayVouch.Testing;
using MoneyAmount = PayVouch.Core.Money.Money;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.6-S2-U/I/S: reference adapter over HTTP and redirect customer action.</summary>
public class ReferenceAdapterTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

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

    private static ProviderProfile FakeProfile() => new("fake", 1, false, false, new Dictionary<string, ProfileFact>());

    private static InitiateRequest Request(string reference) => new(
        reference, MoneyAmount.Of(10000, "NGN"), "payer", "payee", "order-1", ["card"], null);

    [Fact]
    public void Mapping_tests_from_recorded_fixtures()
    {
        var accepted = ReferenceProviderAdapter.MapInitiate("""{"accepted":true,"providerRef":"fake-req-1"}""");
        Assert.True(accepted.Accepted);
        Assert.Equal("fake-req-1", accepted.ProviderRef);
        Assert.Null(accepted.NextAction);

        var rejected = ReferenceProviderAdapter.MapInitiate("""{"accepted":false,"error":{"kind":"Rejected","code":"card_declined","message":"declined"}}""");
        Assert.False(rejected.Accepted);
        Assert.Equal(ProviderErrorKind.Rejected, rejected.Error!.Kind);

        var redirect = ReferenceProviderAdapter.MapInitiate("""{"accepted":true,"providerRef":"fake-req-2","nextAction":{"kind":"redirect","url":"http://x/pay","expiresAt":"2030-01-01T00:00:00+00:00"}}""");
        Assert.NotNull(redirect.NextAction);
        Assert.Equal("redirect", redirect.NextAction!.Kind);
        Assert.Equal("http://x/pay", redirect.NextAction.Url);

        var status = ReferenceProviderAdapter.MapStatus("""{"status":"accepted","providerRef":"fake-req-1","amountMinor":10000,"currency":"NGN"}""");
        Assert.Equal("accepted", status.Status);
        Assert.Equal(10000, status.AmountMinor);
        Assert.Equal("NGN", status.Currency);
    }

    [Fact]
    public async Task Contract_suite_passes_against_fake_over_http()
    {
        using var server = new FakeProviderServer();
        server.Start();
        var adapter = new ReferenceProviderAdapter(server.BaseUrl,
            new StaticSecretSource(("webhook-secret", "test-webhook-secret")), timeout: TimeSpan.FromSeconds(5));

        Assert.True(adapter.Capabilities.Initiate);
        Assert.True(adapter.Capabilities.StatusQuery);
        Assert.True(adapter.Capabilities.WebhookVerification);

        var accepted = await adapter.InitiateAsync(Request("req-http-ok"));
        Assert.True(accepted.Accepted);
        Assert.Equal("fake-req-http-ok", accepted.ProviderRef);

        server.Script("req-http-no", FakeBehaviour.Reject);
        var rejected = await adapter.InitiateAsync(Request("req-http-no"));
        Assert.False(rejected.Accepted);
        Assert.Equal(ProviderErrorKind.Rejected, rejected.Error!.Kind);

        server.Script("req-http-slow", FakeBehaviour.Delay);
        var slow = await adapter.InitiateAsync(Request("req-http-slow"), new CancellationTokenSource(TimeSpan.FromMilliseconds(300)).Token);
        Assert.False(slow.Accepted);
        Assert.Equal(ProviderErrorKind.Timeout, slow.Error!.Kind);

        server.Script("req-http-lost", FakeBehaviour.AcceptThenLoseResponse);
        var lost = await adapter.InitiateAsync(Request("req-http-lost"));
        Assert.False(lost.Accepted);
        Assert.Equal(ProviderErrorKind.Timeout, lost.Error!.Kind);

        var status = await adapter.QueryStatusAsync("req-http-ok");
        Assert.Equal("accepted", status.Status);

        var body = Encoding.UTF8.GetBytes("""{"eventId":"evt-1"}""");
        var signature = Convert.ToHexString(
            System.Security.Cryptography.HMACSHA256.HashData(Encoding.UTF8.GetBytes("test-webhook-secret"), body)).ToLowerInvariant();
        var verified = await adapter.VerifyWebhookAsync(body, new Dictionary<string, string> { ["x-fake-signature"] = signature });
        Assert.True(verified.Verified);
        var forged = await adapter.VerifyWebhookAsync(body, new Dictionary<string, string> { ["x-fake-signature"] = "wrong" });
        Assert.False(forged.Verified);
    }

    [Fact]
    public async Task Redirect_next_action_with_expiry()
    {
        using var server = new FakeProviderServer();
        server.Start();
        server.Script("req-redirect", FakeBehaviour.Redirect);
        var adapter = new ReferenceProviderAdapter(server.BaseUrl, new StaticSecretSource(("webhook-secret", "test-webhook-secret")));
        var result = await adapter.InitiateAsync(Request("req-redirect"));
        Assert.True(result.Accepted);
        Assert.NotNull(result.NextAction);
        Assert.Equal("redirect", result.NextAction!.Kind);
        Assert.Contains("/pay?ref=req-redirect", result.NextAction.Url);
        Assert.True(result.NextAction.ExpiresAt > DateTimeOffset.UtcNow);
    }

    private static async Task<(Guid TenantId, Guid OperationId)> SeedAndExecuteUnknownAsync(ReferenceProviderAdapter adapter, string reference)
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
        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var outcome = await engine.ExecuteAsync(TenantContext.Create(tenantId), operationId, adapter, Request(reference));
        Assert.Equal(Core.Execution.OutcomeKind.Unknown, outcome.Kind);
        return (tenantId, operationId);
    }

    [Fact]
    public async Task One_test_checkout_end_to_end()
    {
        using var server = new FakeProviderServer();
        server.Start();
        server.Script("req-e2e", FakeBehaviour.AcceptThenLoseResponse);
        var adapter = new ReferenceProviderAdapter(server.BaseUrl, new StaticSecretSource(("webhook-secret", "test-webhook-secret")));

        var (tenantId, operationId) = await SeedAndExecuteUnknownAsync(adapter, "req-e2e");
        var tenant = TenantContext.Create(tenantId);

        // Return endpoint: forged result parameters have no effect; verification is server-side.
        var returned = await adapter.HandleReturnAsync("req-e2e");
        Assert.Equal("accepted", returned.Status);

        var confirmer = new PaymentConfirmer(new OperationStore(TestConnString()), TestConnString());
        var final = await confirmer.ConfirmAsync(tenant, operationId, adapter, FakeProfile(), MoneyAmount.Of(10000, "NGN"));
        Assert.Equal("SUCCEEDED", final);
    }

    [Fact]
    public async Task Amount_or_currency_mismatch_holds_the_operation()
    {
        using var server = new FakeProviderServer();
        server.Start();
        server.Script("req-mismatch", FakeBehaviour.AcceptThenLoseResponse);
        var adapter = new ReferenceProviderAdapter(server.BaseUrl, new StaticSecretSource(("webhook-secret", "test-webhook-secret")));

        var (tenantId, operationId) = await SeedAndExecuteUnknownAsync(adapter, "req-mismatch");
        var confirmer = new PaymentConfirmer(new OperationStore(TestConnString()), TestConnString());

        // Server reports 10000 NGN; we expected 9999 -> mismatch -> held.
        var final = await confirmer.ConfirmAsync(TenantContext.Create(tenantId), operationId, adapter, FakeProfile(), MoneyAmount.Of(9999, "NGN"));
        Assert.Equal("QUARANTINED", final);

        var state = await new OperationStore(TestConnString()).GetOperationStateAsync(TenantContext.Create(tenantId), operationId);
        Assert.Equal("QUARANTINED", state!.ExecutionState);
    }
}
