using System.Text.Json;
using Npgsql;
using PayVouch.Core.Idempotency;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.5-S1-U/I/S: durable idempotency and reservation.</summary>
public class IdempotencyTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static string VectorsDir()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "conformance"))) dir = dir.Parent;
        return Path.Combine(dir!.FullName, "conformance", "vectors");
    }

    [Fact]
    public void Kit_fingerprint_vectors()
    {
        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(VectorsDir(), "idempotency.json")));
        foreach (var v in doc.RootElement.GetProperty("vectors").EnumerateArray())
        {
            var canonical = v.GetProperty("canonicalJson").GetString()!;
            Assert.Equal(v.GetProperty("expectedFingerprint").GetString(), IdempotencyFingerprint.Compute(canonical));
        }
    }

    [Fact]
    public void Key_validation()
    {
        Assert.Throws<MissingIdempotencyKeyException>(() => IdempotencyKey.Validate(null));
        Assert.Throws<MissingIdempotencyKeyException>(() => IdempotencyKey.Validate(""));
        Assert.Throws<ArgumentException>(() => IdempotencyKey.Validate(new string('a', 201)));
        Assert.Throws<ArgumentException>(() => IdempotencyKey.Validate("bad\nkey"));
        Assert.Equal("order-1001", IdempotencyKey.Validate("order-1001"));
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

    private static string Fingerprint(int amount) =>
        IdempotencyFingerprint.Compute($"{{\"amount\":{{\"amountMinor\":\"{amount}\",\"currency\":\"NGN\"}},\"idemKey\":\"k\",\"op\":\"charge\",\"tenantId\":\"t\"}}");

    [Fact]
    public async Task C001_100_concurrent_identical_requests_make_one_operation()
    {
        var (tenantId, intentId) = await SeedTenantAndIntentAsync();
        var store = new IdempotencyStore(TestConnString());
        var tenant = TenantContext.Create(tenantId);
        var fingerprint = Fingerprint(10000);

        var results = await Task.WhenAll(Enumerable.Range(0, 100).Select(_ => Task.Run(() =>
            store.ReserveAsync(tenant, "order-1001", fingerprint, intentId, 1))));

        Assert.Equal(1, results.Count(r => r.Kind == ReservationKind.Created));
        Assert.Equal(99, results.Count(r => r.Kind == ReservationKind.Replay));
        var created = results.Single(r => r.Kind == ReservationKind.Created);
        Assert.All(results.Where(r => r.Kind == ReservationKind.Replay),
            r => Assert.Equal(created.OperationId, r.OperationId));

        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using var count = new NpgsqlCommand(
            "SELECT COUNT(*) FROM operation WHERE tenant_id=@t", connection);
        count.Parameters.AddWithValue("t", tenantId);
        Assert.Equal(1L, (long)(await count.ExecuteScalarAsync())!);
    }

    [Fact]
    public async Task C002_same_key_different_amount_is_mismatch()
    {
        var (tenantId, intentId) = await SeedTenantAndIntentAsync();
        var store = new IdempotencyStore(TestConnString());
        var tenant = TenantContext.Create(tenantId);

        var first = await store.ReserveAsync(tenant, "order-1001", Fingerprint(10000), intentId, 1);
        Assert.Equal(ReservationKind.Created, first.Kind);

        var second = await store.ReserveAsync(tenant, "order-1001", Fingerprint(10001), intentId, 1);
        Assert.Equal(ReservationKind.Mismatch, second.Kind);
    }

    [Fact]
    public async Task Same_key_different_tenant_is_allowed()
    {
        var (tenantA, intentA) = await SeedTenantAndIntentAsync();
        var (tenantB, intentB) = await SeedTenantAndIntentAsync();
        var store = new IdempotencyStore(TestConnString());
        var fingerprint = Fingerprint(10000);

        var a = await store.ReserveAsync(TenantContext.Create(tenantA), "order-1001", fingerprint, intentA, 1);
        var b = await store.ReserveAsync(TenantContext.Create(tenantB), "order-1001", fingerprint, intentB, 1);
        Assert.Equal(ReservationKind.Created, a.Kind);
        Assert.Equal(ReservationKind.Created, b.Kind);
        Assert.NotEqual(a.OperationId, b.OperationId);
    }

    [Fact]
    public async Task Failed_reservation_leaves_no_partial_state()
    {
        var (tenantId, _) = await SeedTenantAndIntentAsync();
        var store = new IdempotencyStore(TestConnString());
        var tenant = TenantContext.Create(tenantId);
        var missingIntent = Guid.NewGuid(); // no payment_intent row: FK violation

        await Assert.ThrowsAsync<PostgresException>(() =>
            store.ReserveAsync(tenant, "order-fail", Fingerprint(10000), missingIntent, 1));

        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using var count = new NpgsqlCommand(
            "SELECT COUNT(*) FROM idempotency_key WHERE tenant_id=@t AND idem_key='order-fail'", connection);
        count.Parameters.AddWithValue("t", tenantId);
        Assert.Equal(0L, (long)(await count.ExecuteScalarAsync())!);
    }

    [Fact]
    public async Task Repeat_request_replays_same_operation()
    {
        var (tenantId, intentId) = await SeedTenantAndIntentAsync();
        var store = new IdempotencyStore(TestConnString());
        var tenant = TenantContext.Create(tenantId);
        var fingerprint = Fingerprint(10000);

        var first = await store.ReserveAsync(tenant, "order-1001", fingerprint, intentId, 1);
        var second = await store.ReserveAsync(tenant, "order-1001", fingerprint, intentId, 1);
        Assert.Equal(ReservationKind.Created, first.Kind);
        Assert.Equal(ReservationKind.Replay, second.Kind);
        Assert.Equal(first.OperationId, second.OperationId);
        Assert.Equal(first.PublicRef!.Value, second.PublicRef!.Value);
    }
}
