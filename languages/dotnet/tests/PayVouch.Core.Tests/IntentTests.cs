using System.Text.Json;
using Npgsql;
using PayVouch.Core.Intents;
using PayVouch.Storage.PostgreSql;
using MoneyAmount = PayVouch.Core.Money.Money;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.3-S2-U/I/S: payment intent and canonical digest.</summary>
public class IntentTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string VectorsDir()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "conformance"))) dir = dir.Parent;
        return Path.Combine(dir!.FullName, "conformance", "vectors");
    }

    private static JsonElement Meta(string json) => JsonDocument.Parse(json).RootElement.Clone();

    private static PaymentIntent VectorIntent(string name)
    {
        var tenant = Guid.Parse("0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0e");
        return name switch
        {
            "minimal-ngn" => new PaymentIntent(
                Guid.Parse("0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0d"), 1, tenant,
                MoneyAmount.Of(10000, "NGN"), "payer_001", "payee_001", "order-1001",
                [], null, null, new Dictionary<string, JsonElement>()),
            "full-usd-utf8" => new PaymentIntent(
                Guid.Parse("0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c0f"), 2, tenant,
                MoneyAmount.Of(2500, "USD"), "payer_002", "payee_002", "invoice-77",
                ["card", "bank_transfer"], new DateTimeOffset(2026, 12, 1, 12, 0, 0, TimeSpan.Zero),
                new IntentLimits(1),
                new Dictionary<string, JsonElement> { ["note"] = Meta("\"utf8-✓\""), ["order"] = Meta("\"A-1\"") }),
            "boundary-max-jpy" => new PaymentIntent(
                Guid.Parse("0199a3f2-7c1e-7b2a-9c4d-5e6f7a8b9c10"), 1, tenant,
                MoneyAmount.Of(long.MaxValue, "JPY"), "payer_003", "payee_003", "boundary-max",
                ["bank_transfer"], null, null, new Dictionary<string, JsonElement>()),
            _ => throw new ArgumentException(name),
        };
    }

    [Fact]
    public void Spec_vectors_produce_identical_canonical_json_and_digests()
    {
        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(VectorsDir(), "intent-digest.json")));
        foreach (var v in doc.RootElement.GetProperty("vectors").EnumerateArray())
        {
            var name = v.GetProperty("name").GetString()!;
            var intent = VectorIntent(name);
            Assert.Equal(v.GetProperty("canonicalJson").GetString(), intent.ToCanonicalJson());
            Assert.Equal(v.GetProperty("expectedDigest").GetString(), intent.Digest());
        }
    }

    [Fact]
    public void Critical_field_change_changes_digest_and_version()
    {
        var v1 = VectorIntent("minimal-ngn");
        var mutated = new PaymentIntent(
            v1.IntentId, 1, v1.TenantId, MoneyAmount.Of(10001, "NGN"),
            v1.PayerRef, v1.PayeeRef, v1.Purpose, v1.Methods, v1.ExpiresAt, v1.Limits, v1.Metadata);
        using var doc = JsonDocument.Parse(File.ReadAllText(Path.Combine(VectorsDir(), "intent-digest.json")));
        var expected = doc.RootElement.GetProperty("mutations")[0].GetProperty("expectedDigest").GetString();
        Assert.Equal(expected, mutated.Digest());
        Assert.NotEqual(v1.Digest(), mutated.Digest());

        var v2 = v1.Revise(amount: MoneyAmount.Of(10001, "NGN"));
        Assert.Equal(2, v2.Version);
        Assert.NotEqual(v1.Digest(), v2.Digest());
        Assert.Equal(v1.IntentId, v2.IntentId);
    }

    [Fact]
    public void Canonical_json_sorts_keys_and_escapes_unicode()
    {
        var intent = new PaymentIntent(
            Guid.NewGuid(), 1, Guid.NewGuid(), MoneyAmount.Of(1, "NGN"),
            "p", "e", "test", [], null, null,
            new Dictionary<string, JsonElement> { ["b"] = Meta("1"), ["a"] = Meta("\"x\u2028y\"") });
        var canonical = intent.ToCanonicalJson();
        Assert.Contains("\"metadata\":{\"a\":\"x\\u2028y\",\"b\":1}", canonical);
    }

    [Fact]
    public void Sensitive_data_is_rejected()
    {
        Assert.Throws<ArgumentException>(() => new PaymentIntent(
            Guid.NewGuid(), 1, Guid.NewGuid(), MoneyAmount.Of(1, "NGN"),
            "p", "e", "card 4111 1111 1111 1111", [], null, null,
            new Dictionary<string, JsonElement>()));
        Assert.Throws<ArgumentException>(() => new PaymentIntent(
            Guid.NewGuid(), 1, Guid.NewGuid(), MoneyAmount.Of(1, "NGN"),
            "p", "e", "ok", [], null, null,
            new Dictionary<string, JsonElement> { ["note"] = Meta("\"4111 1111 1111 1111\"") }));
    }

    [Fact]
    public async Task Persist_two_versions_of_one_intent()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        var connString = $"{host};Database=payvouch_test;Maximum Pool Size=250";
        var tenantId = Guid.NewGuid();
        await using (var connection = new NpgsqlConnection(connString))
        {
            await connection.OpenAsync();
            await using var insert = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection);
            insert.Parameters.AddWithValue("t", tenantId);
            await insert.ExecuteNonQueryAsync();
        }

        var v1 = PaymentIntent.Create(tenantId, MoneyAmount.Of(10000, "NGN"), "payer", "payee", "order-1", []);
        var v2 = v1.Revise(amount: MoneyAmount.Of(10001, "NGN"));
        var store = new PostgresIntentStore(connString);
        await store.SaveAsync(v1);
        await store.SaveAsync(v2);

        var stored1 = await store.GetAsync(tenantId, v1.IntentId, 1);
        var stored2 = await store.GetAsync(tenantId, v1.IntentId, 2);
        Assert.NotNull(stored1);
        Assert.NotNull(stored2);
        Assert.Equal(v1.Digest(), stored1.Digest);
        Assert.Equal(v2.Digest(), stored2.Digest);
        Assert.NotEqual(stored1.Digest, stored2.Digest);
        Assert.Equal(v1.ToCanonicalJson(), stored1.CanonicalJson);
    }
}
