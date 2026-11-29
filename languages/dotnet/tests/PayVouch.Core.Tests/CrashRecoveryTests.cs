using Npgsql;
using PayVouch.Core.Lifecycle;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;
using PayVouch.Providers;
using PayVouch.Storage.PostgreSql;
using PayVouch.Testing;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.5-S4-U/I/S: crash recovery.</summary>
public class CrashRecoveryTests : IAsyncLifetime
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

    [Fact]
    public void Lease_expiry_rules()
    {
        Assert.Equal(60, CrashRecoverySweeper.LeaseSeconds(TimeSpan.FromSeconds(10)));
        Assert.Equal(130, CrashRecoverySweeper.LeaseSeconds(TimeSpan.FromSeconds(100)));
    }

    private static async Task<(Guid TenantId, Guid OperationId)> SeedInFlightAsync(string leaseInterval)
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
            "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,'IN_FLIGHT')", connection))
        {
            o.Parameters.AddWithValue("t", tenantId);
            o.Parameters.AddWithValue("o", operationId);
            o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
            o.Parameters.AddWithValue("i", intentId);
            await o.ExecuteNonQueryAsync();
        }
        await using (var a = new NpgsqlCommand(
            $"INSERT INTO attempt(tenant_id,operation_id,attempt_no,provider_id,provider_request_ref,dispatch_state,fencing_token,lease_expires_at) VALUES (@t,@o,1,'fake','req-crash','DISPATCHING',1,now() + interval '{leaseInterval}')", connection))
        {
            a.Parameters.AddWithValue("t", tenantId);
            a.Parameters.AddWithValue("o", operationId);
            await a.ExecuteNonQueryAsync();
        }
        return (tenantId, operationId);
    }

    [Fact]
    public async Task Stale_in_flight_is_swept_to_unknown()
    {
        var (tenantId, operationId) = await SeedInFlightAsync("-1 minute");
        var sweeper = new CrashRecoverySweeper(new OperationStore(TestConnString()), TestConnString());
        Assert.Equal(1, await sweeper.SweepAsync(tenantId));
        Assert.Equal(0, await sweeper.SweepAsync(tenantId)); // resumable: second sweep finds nothing

        var state = await new OperationStore(TestConnString()).GetOperationStateAsync(TenantContext.Create(tenantId), operationId);
        Assert.Equal("UNKNOWN", state!.ExecutionState);
    }

    [Fact]
    public async Task Fresh_lease_is_not_swept()
    {
        var (tenantId, _) = await SeedInFlightAsync("1 hour");
        var sweeper = new CrashRecoverySweeper(new OperationStore(TestConnString()), TestConnString());
        Assert.Equal(0, await sweeper.SweepAsync(tenantId));
    }

    [Fact]
    public async Task Stale_worker_cannot_write()
    {
        var (tenantId, operationId) = await SeedInFlightAsync("-1 minute");
        var store = new OperationStore(TestConnString());
        var tenant = TenantContext.Create(tenantId);
        var before = await store.GetOperationStateAsync(tenant, operationId);

        var sweeper = new CrashRecoverySweeper(store, TestConnString());
        await sweeper.SweepAsync(tenantId);

        await Assert.ThrowsAsync<ConcurrencyException>(() =>
            store.TransitionAsync(tenant, operationId, before!.RowVersion, LifecycleDimension.Execution, "IN_FLIGHT", "confirmed_success", cancellationToken: CancellationToken.None));
    }

    [Fact]
    public async Task Kill_after_dispatch_shows_at_most_one_provider_call()
    {
        // Crash AFTER the provider call but BEFORE the outcome was recorded.
        var (tenantId, operationId) = await SeedInFlightAsync("-1 minute");
        var fake = new FakeProvider();
        // Simulate the provider call that happened before the crash:
        await fake.CallAsync("req-crash", "payload");
        Assert.Equal(1, fake.CallCount);

        var sweeper = new CrashRecoverySweeper(new OperationStore(TestConnString()), TestConnString());
        await sweeper.SweepAsync();

        // Recovery resolves via status query; never re-dispatches.
        var profile = ProviderProfileLoader.LoadFile(Path.Combine(ProfilesDir(), "paystack", "profile.yaml"));
        var resolver = new OutcomeResolver(new OperationStore(TestConnString()), TestConnString());
        var final = await resolver.ResolveAsync(TenantContext.Create(tenantId), operationId, fake, profile);
        Assert.Equal("SUCCEEDED", final);
        Assert.Equal(1, fake.CallCount); // still exactly one provider call
    }

    [Fact]
    public async Task Kill_before_dispatch_recovers_without_any_provider_call()
    {
        // Crash AFTER attempt commit but BEFORE dispatch: provider never called.
        var (tenantId, operationId) = await SeedInFlightAsync("-1 minute");
        var fake = new FakeProvider();
        Assert.Equal(0, fake.CallCount);

        var sweeper = new CrashRecoverySweeper(new OperationStore(TestConnString()), TestConnString());
        await sweeper.SweepAsync();

        var profile = ProviderProfileLoader.LoadFile(Path.Combine(ProfilesDir(), "paystack", "profile.yaml"));
        var resolver = new OutcomeResolver(new OperationStore(TestConnString()), TestConnString());
        var final = await resolver.ResolveAsync(TenantContext.Create(tenantId), operationId, fake, profile);
        Assert.Equal("SUCCEEDED", final);
        Assert.Equal(0, fake.CallCount); // recovery never re-dispatches
    }
}
