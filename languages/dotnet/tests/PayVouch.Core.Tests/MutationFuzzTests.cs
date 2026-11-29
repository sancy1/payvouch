using PayVouch.Core.Lifecycle;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using PayVouch.Testing;
using Xunit;
using MoneyAmount = PayVouch.Core.Money.Money;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.7-S1-U: mutation and fuzz tests on money, state and webhook.</summary>
public class MutationFuzzTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    [Fact]
    public void Money_fuzz_allocate_parts_always_sum_to_whole()
    {
        var random = new Random(42);
        for (var i = 0; i < 1000; i++)
        {
            var total = random.NextInt64(1, 1_000_000_000);
            var weights = Enumerable.Range(0, random.Next(1, 6)).Select(_ => (long)random.Next(1, 100)).ToList();
            var parts = MoneyAmount.Allocate(MoneyAmount.Of(total, "NGN"), weights);
            Assert.Equal(total, parts.Sum(p => p.MinorUnits));
            Assert.All(parts, p => Assert.True(p.MinorUnits >= 0));
        }
    }

    [Fact]
    public void State_table_fuzz_every_rule_is_legal_and_random_pairs_are_illegal()
    {
        var random = new Random(7);
        foreach (var dim in Enum.GetValues<LifecycleDimension>())
        {
            var rules = LifecycleTables.AllRules(dim);
            Assert.NotEmpty(rules);
            foreach (var rule in rules)
                Assert.Equal(rule.To, LifecycleTables.TryTransition(dim, rule.From, rule.Event));

            var states = LifecycleTables.KnownStates(dim);
            var events = rules.Select(r => r.Event).Distinct().ToList();
            for (var i = 0; i < 500; i++)
            {
                var from = states.ElementAt(random.Next(states.Count));
                var ev = events[random.Next(events.Count)];
                var legal = rules.Any(r => r.From == from && r.Event == ev);
                var result = LifecycleTables.TryTransition(dim, from, ev);
                Assert.Equal(legal, result is not null);
            }
        }
    }

    [Fact]
    public async Task Webhook_fuzz_random_bytes_never_change_state()
    {
        var random = new Random(99);
        var verifier = new FakeWebhookVerifier("test-webhook-secret");
        var inbox = new WebhookInbox(TestConnString(), new OperationStore(TestConnString()));
        var tenantId = Guid.NewGuid();
        await using (var connection = new Npgsql.NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using var t = new Npgsql.NpgsqlCommand("INSERT INTO tenant VALUES (@t, now()) ON CONFLICT DO NOTHING", connection);
            t.Parameters.AddWithValue("t", tenantId);
            await t.ExecuteNonQueryAsync();
        }
        var tenant = TenantContext.Create(tenantId);

        for (var i = 0; i < 200; i++)
        {
            var length = random.Next(0, 512);
            var bytes = new byte[length];
            random.NextBytes(bytes);
            var headers = new Dictionary<string, string> { [FakeWebhookVerifier.SignatureHeader] = Convert.ToHexString(bytes).ToLowerInvariant() };
            var receipt = await inbox.ReceiveAsync(tenant, "fake", bytes, headers, verifier);
            Assert.Equal(WebhookReceiptKind.Rejected, receipt.Kind);
        }
    }
}
