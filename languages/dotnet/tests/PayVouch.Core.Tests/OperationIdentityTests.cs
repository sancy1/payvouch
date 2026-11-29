using System.Text.Json;
using Npgsql;
using PayVouch.Core.Operations;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using ExecutionState = PayVouch.Core.ExecutionState;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.3-S3-U/I/S: payment operation identity.</summary>
public class OperationIdentityTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string VectorsDir()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "conformance"))) dir = dir.Parent;
        return Path.Combine(dir!.FullName, "conformance", "vectors");
    }

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    [Fact]
    public void PublicRef_format_vectors()
    {
        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(VectorsDir(), "identity.json")));
        foreach (var v in doc.RootElement.GetProperty("valid").EnumerateArray())
            Assert.Equal(v.GetString(), PublicRef.Parse(v.GetString()!).Value);
        foreach (var v in doc.RootElement.GetProperty("invalid").EnumerateArray())
            Assert.Throws<ArgumentException>(() => PublicRef.Parse(v.GetProperty("ref").GetString()!));
    }

    [Fact]
    public void PublicRef_generation_is_unique_and_provider_safe()
    {
        var refs = Enumerable.Range(0, 1000).Select(_ => PublicRef.New().Value).ToList();
        Assert.Equal(refs.Count, refs.Distinct().Count());
        Assert.All(refs, r => Assert.Matches(@"^pv-[0-9a-f]{32}$", r));
    }

    private static async Task<(Guid TenantId, Guid IntentId)> SeedTenantAndIntentAsync()
    {
        var tenantId = Guid.NewGuid();
        var intentId = Guid.NewGuid();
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
        return (tenantId, intentId);
    }

    [Fact]
    public async Task Duplicate_public_ref_rejected_under_concurrency()
    {
        var (tenantId, intentId) = await SeedTenantAndIntentAsync();
        var store = new OperationStore(TestConnString());
        var sharedRef = PublicRef.New();
        await store.SaveOperationAsync(new Operation(Guid.NewGuid(), sharedRef, tenantId, intentId, 1, ExecutionState.Created));

        var tasks = Enumerable.Range(0, 20).Select(_ => Task.Run(async () =>
        {
            try
            {
                await store.SaveOperationAsync(new Operation(Guid.NewGuid(), sharedRef, tenantId, intentId, 1, ExecutionState.Created));
                return false;
            }
            catch (PostgresException ex) when (ex.SqlState == "23505") { return true; }
        })).ToList();
        var results = await Task.WhenAll(tasks);
        Assert.All(results, r => Assert.True(r));
    }

    [Fact]
    public async Task Concurrent_operations_all_succeed_with_distinct_refs()
    {
        var (tenantId, intentId) = await SeedTenantAndIntentAsync();
        var store = new OperationStore(TestConnString());
        var tasks = Enumerable.Range(0, 50).Select(_ => Task.Run(async () =>
        {
            var op = new Operation(Guid.NewGuid(), PublicRef.New(), tenantId, intentId, 1, ExecutionState.Created);
            await store.SaveOperationAsync(op);
            return op;
        })).ToList();
        var ops = await Task.WhenAll(tasks);
        Assert.Equal(50, ops.Select(o => o.PublicRef.Value).Distinct().Count());
    }

    [Fact]
    public async Task Look_up_by_provider_reference_resolves_to_one_operation()
    {
        var (tenantId, intentId) = await SeedTenantAndIntentAsync();
        var store = new OperationStore(TestConnString());
        var op = new Operation(Guid.NewGuid(), PublicRef.New(), tenantId, intentId, 1, ExecutionState.Created);
        await store.SaveOperationAsync(op);
        await store.SaveAttemptAsync(new Attempt(op.OperationId, tenantId, 1, "fake", "req-abc-123", "prov-ref-1", "PREPARED", 1));

        var tenant = TenantContext.Create(tenantId);
        var byPublic = await store.ResolveByPublicRefAsync(tenant, op.PublicRef.Value);
        var byProvider = await store.ResolveByProviderRequestRefAsync(tenant, "fake", "req-abc-123");
        Assert.NotNull(byPublic);
        Assert.NotNull(byProvider);
        Assert.Equal(op.OperationId, byPublic!.OperationId);
        Assert.Equal(op.OperationId, byProvider!.OperationId);
        Assert.Equal(op.PublicRef.Value, byProvider.PublicRef.Value);

        // Cross-tenant resolution returns nothing.
        var otherTenant = TenantContext.Create(Guid.NewGuid());
        Assert.Null(await store.ResolveByPublicRefAsync(otherTenant, op.PublicRef.Value));
        Assert.Null(await store.ResolveByProviderRequestRefAsync(otherTenant, "fake", "req-abc-123"));
    }
}
