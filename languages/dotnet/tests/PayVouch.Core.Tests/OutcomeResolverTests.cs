using System.Text.Json;
using Npgsql;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;
using PayVouch.Providers;
using PayVouch.Storage.PostgreSql;
using PayVouch.Testing;
using MoneyAmount = PayVouch.Core.Money.Money;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.5-S3-U/I/S: outcome resolver, unresolved queue and operator resolution.</summary>
public class OutcomeResolverTests : IAsyncLifetime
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

    private static ProviderProfile PaystackProfile() =>
        ProviderProfileLoader.LoadFile(Path.Combine(ProfilesDir(), "paystack", "profile.yaml"));

    private static ProviderProfile ConclusiveProfile() => new("fake", 1, false, false,
        new Dictionary<string, ProfileFact> { ["not_found_conclusive"] = new("conclusive", ProfileFactStatus.DocumentedAndProbed, []) });

    private static async Task<(Guid TenantId, Guid OperationId)> SeedAndExecuteUnknownAsync(FakeProvider fake, string reference)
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
        var request = new InitiateRequest(reference, MoneyAmount.Of(10000, "NGN"), "payer", "payee", "order-1", ["card"], null);
        var outcome = await engine.ExecuteAsync(TenantContext.Create(tenantId), operationId, fake, request);
        Assert.Equal(Core.Execution.OutcomeKind.Unknown, outcome.Kind);
        return (tenantId, operationId);
    }

    [Fact]
    public void Resolver_schedule_backoff()
    {
        Assert.Equal(TimeSpan.FromMinutes(1), ResolverSchedule.NextDelay(0));
        Assert.Equal(TimeSpan.FromMinutes(5), ResolverSchedule.NextDelay(1));
        Assert.Equal(TimeSpan.FromHours(24), ResolverSchedule.NextDelay(5));
        Assert.Equal(TimeSpan.FromHours(24), ResolverSchedule.NextDelay(100));
    }

    [Fact]
    public async Task C003_lost_response_resolves_to_success_with_one_charge()
    {
        var fake = new FakeProvider();
        fake.Script("req-c3", FakeBehaviour.AcceptThenLoseResponse);
        var (tenantId, operationId) = await SeedAndExecuteUnknownAsync(fake, "req-c3");

        var resolver = new OutcomeResolver(new OperationStore(TestConnString()), TestConnString());
        var final = await resolver.ResolveAsync(TenantContext.Create(tenantId), operationId, fake, PaystackProfile());
        Assert.Equal("SUCCEEDED", final);
        Assert.Equal(1, fake.CallCount); // only the initiate call; queries are not provider calls
    }

    [Fact]
    public async Task C004_inconclusive_not_found_stays_unknown()
    {
        var fake = new FakeProvider();
        fake.Script("req-c4", FakeBehaviour.LoseResponse, FakeBehaviour.NotFound);
        var (tenantId, operationId) = await SeedAndExecuteUnknownAsync(fake, "req-c4");

        var resolver = new OutcomeResolver(new OperationStore(TestConnString()), TestConnString());
        var final = await resolver.ResolveAsync(TenantContext.Create(tenantId), operationId, fake, PaystackProfile());
        Assert.Equal("UNKNOWN", final);
        Assert.Equal(1, fake.CallCount);
    }

    [Fact]
    public async Task C005_conclusive_not_found_records_not_executed_without_retry()
    {
        var fake = new FakeProvider();
        fake.Script("req-c5", FakeBehaviour.LoseResponse, FakeBehaviour.NotFound);
        var (tenantId, operationId) = await SeedAndExecuteUnknownAsync(fake, "req-c5");

        var resolver = new OutcomeResolver(new OperationStore(TestConnString()), TestConnString());
        var final = await resolver.ResolveAsync(TenantContext.Create(tenantId), operationId, fake, ConclusiveProfile());
        Assert.Equal("NOT_EXECUTED", final);
        Assert.Equal(1, fake.CallCount);
    }

    [Fact]
    public async Task Unresolved_queue_has_age_value_and_owner()
    {
        var fake = new FakeProvider();
        fake.Script("req-q", FakeBehaviour.LoseResponse, FakeBehaviour.NotFound);
        var (tenantId, operationId) = await SeedAndExecuteUnknownAsync(fake, "req-q");

        var resolver = new OutcomeResolver(new OperationStore(TestConnString()), TestConnString());
        var unresolved = await resolver.UnresolvedAsync();
        var item = unresolved.Single(u => u.OperationId == operationId);
        Assert.Equal(tenantId, item.TenantId);
        Assert.Equal(10000, item.AmountMinor);
        Assert.Equal("NGN", item.Currency);
        Assert.True(item.Age >= TimeSpan.Zero);
    }

    [Fact]
    public async Task Conflicting_evidence_opens_a_case()
    {
        var fake = new FakeProvider();
        fake.Script("req-x", FakeBehaviour.LoseResponse, FakeBehaviour.Reject);
        var (tenantId, operationId) = await SeedAndExecuteUnknownAsync(fake, "req-x");

        // Prior evidence says accepted; new query says rejected -> conflict.
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using var evt = new NpgsqlCommand(
                "INSERT INTO operation_event(tenant_id,operation_id,seq,event_type,schema_version,occurred_at,redacted_payload) VALUES (@t,@o,99,'resolution_query',1,now(),'{\"status\":\"accepted\"}'::jsonb)", connection);
            evt.Parameters.AddWithValue("t", tenantId);
            evt.Parameters.AddWithValue("o", operationId);
            await evt.ExecuteNonQueryAsync();
        }

        var resolver = new OutcomeResolver(new OperationStore(TestConnString()), TestConnString());
        var final = await resolver.ResolveAsync(TenantContext.Create(tenantId), operationId, fake, PaystackProfile());
        Assert.Equal("QUARANTINED", final);
    }

    [Fact]
    public async Task Manual_resolution_is_audited_and_requires_reason()
    {
        var fake = new FakeProvider();
        fake.Script("req-m", FakeBehaviour.LoseResponse, FakeBehaviour.NotFound);
        var (tenantId, operationId) = await SeedAndExecuteUnknownAsync(fake, "req-m");
        var resolver = new OutcomeResolver(new OperationStore(TestConnString()), TestConnString());
        var tenant = TenantContext.Create(tenantId);

        await Assert.ThrowsAsync<ArgumentException>(() => resolver.ResolveManuallyAsync(tenant, operationId, "op-1", "", "SUCCEEDED"));
        await Assert.ThrowsAsync<ArgumentException>(() => resolver.ResolveManuallyAsync(tenant, operationId, "", "reason", "SUCCEEDED"));

        var final = await resolver.ResolveManuallyAsync(tenant, operationId, "op-1", "verified with provider dashboard", "SUCCEEDED");
        Assert.Equal("SUCCEEDED", final);

        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using var count = new NpgsqlCommand(
            "SELECT COUNT(*) FROM operation_event WHERE tenant_id=@t AND operation_id=@o AND event_type='manual_resolution'", connection);
        count.Parameters.AddWithValue("t", tenantId);
        count.Parameters.AddWithValue("o", operationId);
        Assert.Equal(1L, (long)(await count.ExecuteScalarAsync())!);
    }
}
