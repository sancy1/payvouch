using System.Reflection;
using Npgsql;
using PayVouch.Core.Execution;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using PayVouch.Testing;
using MoneyAmount = PayVouch.Core.Money.Money;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.5-S2-U/I/S: execute once, typed outcomes, minimal timeouts.</summary>
public class ExecutionEngineTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static async Task<(Guid TenantId, Guid OperationId, Guid IntentId)> SeedOperationAsync()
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
            "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) VALUES (@t,@i,1,100,'NGN','{}',decode(repeat('00',32),'hex'),1)", connection))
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
        return (tenantId, operationId, intentId);
    }

    private static InitiateRequest Request(string reference) => new(
        reference, MoneyAmount.Of(10000, "NGN"), "payer", "payee", "order-1", ["card"], null);

    [Fact]
    public void Unknown_has_no_retry_method()
    {
        var methods = typeof(Outcome).GetMethods(BindingFlags.Public | BindingFlags.Instance | BindingFlags.Static)
            .Select(m => m.Name).ToList();
        Assert.DoesNotContain(methods, m => m.Contains("Retry", StringComparison.OrdinalIgnoreCase));
        Assert.Equal(OutcomeKind.Unknown, Outcome.Unknown().Kind);
    }

    [Fact]
    public async Task Accepted_maps_to_succeeded_with_one_call()
    {
        var (tenantId, operationId, _) = await SeedOperationAsync();
        var fake = new FakeProvider();
        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var outcome = await engine.ExecuteAsync(TenantContext.Create(tenantId), operationId, fake, Request("req-ok"));
        Assert.Equal(OutcomeKind.Succeeded, outcome.Kind);
        Assert.Equal(1, fake.CallCount);

        var state = await new OperationStore(TestConnString()).GetOperationStateAsync(TenantContext.Create(tenantId), operationId);
        Assert.Equal("SUCCEEDED", state!.ExecutionState);
    }

    [Fact]
    public async Task Rejected_maps_to_rejected()
    {
        var (tenantId, operationId, _) = await SeedOperationAsync();
        var fake = new FakeProvider();
        fake.Script("req-no", FakeBehaviour.Reject);
        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var outcome = await engine.ExecuteAsync(TenantContext.Create(tenantId), operationId, fake, Request("req-no"));
        Assert.Equal(OutcomeKind.Rejected, outcome.Kind);
        Assert.Equal(1, fake.CallCount);
    }

    [Fact]
    public async Task Timeout_never_becomes_failure_and_no_hidden_retry()
    {
        var (tenantId, operationId, _) = await SeedOperationAsync();
        var fake = new FakeProvider();
        fake.Script("req-slow", FakeBehaviour.Delay);
        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var outcome = await engine.ExecuteAsync(TenantContext.Create(tenantId), operationId, fake, Request("req-slow"), TimeSpan.FromMilliseconds(200));
        Assert.Equal(OutcomeKind.Unknown, outcome.Kind);
        Assert.Equal(1, fake.CallCount); // no automatic retry

        var state = await new OperationStore(TestConnString()).GetOperationStateAsync(TenantContext.Create(tenantId), operationId);
        Assert.Equal("UNKNOWN", state!.ExecutionState);
    }

    [Fact]
    public async Task Lost_response_is_unknown_smoke()
    {
        var (tenantId, operationId, _) = await SeedOperationAsync();
        var fake = new FakeProvider();
        fake.Script("req-lost", FakeBehaviour.AcceptThenLoseResponse);
        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var outcome = await engine.ExecuteAsync(TenantContext.Create(tenantId), operationId, fake, Request("req-lost"));
        Assert.Equal(OutcomeKind.Unknown, outcome.Kind);
        Assert.Equal(1, fake.CallCount);
    }

    [Fact]
    public async Task Concurrent_execute_calls_dispatch_exactly_once()
    {
        var (tenantId, operationId, _) = await SeedOperationAsync();
        var fake = new FakeProvider();
        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var tenant = TenantContext.Create(tenantId);

        var results = await Task.WhenAll(Enumerable.Range(0, 10).Select(_ => Task.Run(async () =>
        {
            try { await engine.ExecuteAsync(tenant, operationId, fake, Request("req-conc")); return "ok"; }
            catch (Exception) { return "blocked"; }
        })));
        Assert.Equal(1, results.Count(r => r == "ok"));
        Assert.Equal(1, fake.CallCount);
    }

    [Fact]
    public async Task Second_execute_after_completion_is_refused()
    {
        var (tenantId, operationId, _) = await SeedOperationAsync();
        var fake = new FakeProvider();
        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var tenant = TenantContext.Create(tenantId);
        await engine.ExecuteAsync(tenant, operationId, fake, Request("req-1"));
        await Assert.ThrowsAsync<InvalidOperationException>(() => engine.ExecuteAsync(tenant, operationId, fake, Request("req-1")));
        Assert.Equal(1, fake.CallCount);
    }

    /// <summary>Adapter stub that accepts with a redirect NextAction (Paystack-style checkout).</summary>
    private sealed class RedirectAdapter : IProviderAdapter
    {
        public string ProviderId => "redirect-fake";
        public ProviderCapabilities Capabilities { get; } = new(true, true, true);
        public Task<InitiateResult> InitiateAsync(InitiateRequest request, CancellationToken cancellationToken = default) =>
            Task.FromResult(InitiateResult.Ok($"ref-{request.ProviderRequestRef}",
                new NextAction("redirect", "https://checkout.example/pay", DateTimeOffset.UtcNow.AddMinutes(30))));
        public Task<StatusResult> QueryStatusAsync(string providerRequestRef, CancellationToken cancellationToken = default) =>
            Task.FromResult(new StatusResult("accepted", providerRequestRef, null));
        public Task<WebhookVerification> VerifyWebhookAsync(ReadOnlyMemory<byte> rawBody, IReadOnlyDictionary<string, string> headers, CancellationToken cancellationToken = default) =>
            Task.FromResult(WebhookVerification.Ok("charge.success"));
    }

    [Fact]
    public async Task Redirect_accept_goes_to_action_required_not_succeeded()
    {
        // Sandbox finding 2026-11-29: Paystack initialize "accepted" means checkout created,
        // payment pending. Must NOT mark SUCCEEDED (lifecycle: provider_requires_action).
        var (tenantId, operationId, _) = await SeedOperationAsync();
        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var outcome = await engine.ExecuteAsync(TenantContext.Create(tenantId), operationId, new RedirectAdapter(), Request("req-redir"));

        Assert.Equal(OutcomeKind.Unknown, outcome.Kind); // final outcome still open
        Assert.NotNull(outcome.NextAction);

        var state = await new OperationStore(TestConnString()).GetOperationStateAsync(TenantContext.Create(tenantId), operationId);
        Assert.Equal("ACTION_REQUIRED", state!.ExecutionState);
    }

    /// <summary>Redirect adapter whose status query stays inconclusive ("unknown").</summary>
    private sealed class InconclusiveAdapter : IProviderAdapter
    {
        public string ProviderId => "inconclusive-fake";
        public ProviderCapabilities Capabilities { get; } = new(true, true, true);
        public Task<InitiateResult> InitiateAsync(InitiateRequest request, CancellationToken cancellationToken = default) =>
            Task.FromResult(InitiateResult.Ok($"ref-{request.ProviderRequestRef}",
                new NextAction("redirect", "https://checkout.example/pay", DateTimeOffset.UtcNow.AddMinutes(30))));
        public Task<StatusResult> QueryStatusAsync(string providerRequestRef, CancellationToken cancellationToken = default) =>
            Task.FromResult(new StatusResult("unknown", null, new ProviderError(ProviderErrorKind.Unknown, null, "still pending")));
        public Task<WebhookVerification> VerifyWebhookAsync(ReadOnlyMemory<byte> rawBody, IReadOnlyDictionary<string, string> headers, CancellationToken cancellationToken = default) =>
            Task.FromResult(WebhookVerification.Ok("charge.success"));
    }

    [Fact]
    public async Task Action_required_expires_to_unknown_when_intent_expired()
    {
        // Lifecycle: ACTION_REQUIRED --action_expired--> UNKNOWN (expiry is not proof of non-payment).
        var (tenantId, operationId, intentId) = await SeedOperationAsync();
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using var cmd = new NpgsqlCommand(
                "UPDATE payment_intent SET expires_at = now() - interval '1 hour' WHERE tenant_id=@t AND intent_id=@i", connection);
            cmd.Parameters.AddWithValue("t", tenantId);
            cmd.Parameters.AddWithValue("i", intentId);
            await cmd.ExecuteNonQueryAsync();
        }

        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var tenant = TenantContext.Create(tenantId);
        await engine.ExecuteAsync(tenant, operationId, new InconclusiveAdapter(), Request("req-exp"));

        var resolver = new OutcomeResolver(new OperationStore(TestConnString()), TestConnString());
        var profile = new ProviderProfile("inconclusive-fake", 1, false, false, new Dictionary<string, ProfileFact>());
        var result = await resolver.ResolveAsync(tenant, operationId, new InconclusiveAdapter(), profile);

        Assert.Equal("UNKNOWN", result);
        var state = await new OperationStore(TestConnString()).GetOperationStateAsync(tenant, operationId);
        Assert.Equal("UNKNOWN", state!.ExecutionState);
    }

    [Fact]
    public async Task Action_required_resolves_to_succeeded_on_confirmed_status()
    {
        var (tenantId, operationId, _) = await SeedOperationAsync();
        var engine = new ExecutionEngine(new OperationStore(TestConnString()));
        var tenant = TenantContext.Create(tenantId);
        await engine.ExecuteAsync(tenant, operationId, new RedirectAdapter(), Request("req-redir2"));

        var resolver = new OutcomeResolver(new OperationStore(TestConnString()), TestConnString());
        var profile = new ProviderProfile("redirect-fake", 1, false, false, new Dictionary<string, ProfileFact>());
        var result = await resolver.ResolveAsync(tenant, operationId, new RedirectAdapter(), profile);

        Assert.Equal("SUCCEEDED", result);
        var state = await new OperationStore(TestConnString()).GetOperationStateAsync(tenant, operationId);
        Assert.Equal("SUCCEEDED", state!.ExecutionState);
    }
}
