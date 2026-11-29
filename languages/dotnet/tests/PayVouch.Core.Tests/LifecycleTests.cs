using Npgsql;
using PayVouch.Core.Lifecycle;
using PayVouch.Core.Operations;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using ExecutionState = PayVouch.Core.ExecutionState;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.4-S1-U/I/S: lifecycle state machine.</summary>
public class LifecycleTests : IAsyncLifetime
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
    public void Every_state_event_pair_is_tested()
    {
        foreach (var dim in Enum.GetValues<LifecycleDimension>())
        {
            var rules = LifecycleTables.AllRules(dim);
            var states = LifecycleTables.KnownStates(dim);
            var events = rules.Select(r => r.Event).Distinct().ToList();
            foreach (var state in states)
            foreach (var evt in events)
            {
                var rule = rules.FirstOrDefault(r => r.From == state && r.Event == evt);
                if (rule is null)
                    Assert.Null(LifecycleTables.TryTransition(dim, state, evt));
                else
                    Assert.Equal(rule.To, LifecycleTables.TryTransition(dim, state, evt));
            }
        }
    }

    [Fact]
    public void Illegal_transitions_are_rejected()
    {
        Assert.Throws<InvalidOperationException>(() => LifecycleTables.RequireTransition(LifecycleDimension.Execution, "CREATED", "confirmed_success"));
        Assert.Throws<InvalidOperationException>(() => LifecycleTables.RequireTransition(LifecycleDimension.Execution, "SUCCEEDED", "dispatch"));
        Assert.Throws<InvalidOperationException>(() => LifecycleTables.RequireTransition(LifecycleDimension.Amount, "FULL", "capture_full"));
        Assert.Null(LifecycleTables.TryTransition(LifecycleDimension.Dispute, "WON", "dispute_opened"));
    }

    [Fact]
    public void Random_legal_walks_never_leave_known_states()
    {
        var random = new Random(7);
        foreach (var dim in Enum.GetValues<LifecycleDimension>())
        {
            var rules = LifecycleTables.AllRules(dim);
            var byFrom = rules.GroupBy(r => r.From).ToDictionary(g => g.Key, g => g.ToList());
            var state = rules[0].From;
            for (var step = 0; step < 50; step++)
            {
                if (!byFrom.TryGetValue(state, out var options) || options.Count == 0) break;
                var rule = options[random.Next(options.Count)];
                Assert.Equal(rule.To, LifecycleTables.RequireTransition(dim, state, rule.Event));
                state = rule.To;
                Assert.Contains(state, LifecycleTables.KnownStates(dim));
            }
        }
    }

    private static async Task<(Guid TenantId, Guid OperationId)> SeedOperationAsync(ExecutionState initial = ExecutionState.Created)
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
            "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,@s)", connection))
        {
            o.Parameters.AddWithValue("t", tenantId);
            o.Parameters.AddWithValue("o", operationId);
            o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
            o.Parameters.AddWithValue("i", intentId);
            o.Parameters.AddWithValue("s", initial.ToStorageString());
            await o.ExecuteNonQueryAsync();
        }
        return (tenantId, operationId);
    }

    [Fact]
    public async Task Happy_path_walk_and_events_written()
    {
        var (tenantId, operationId) = await SeedOperationAsync();
        var store = new OperationStore(TestConnString());
        var tenant = TenantContext.Create(tenantId);

        var to1 = await store.TransitionAsync(tenant, operationId, 0, LifecycleDimension.Execution, "CREATED", "dispatch");
        Assert.Equal("IN_FLIGHT", to1);
        var to2 = await store.TransitionAsync(tenant, operationId, 1, LifecycleDimension.Execution, "IN_FLIGHT", "confirmed_success");
        Assert.Equal("SUCCEEDED", to2);

        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using var count = new NpgsqlCommand(
            "SELECT COUNT(*) FROM operation_event WHERE tenant_id=@t AND operation_id=@o", connection);
        count.Parameters.AddWithValue("t", tenantId);
        count.Parameters.AddWithValue("o", operationId);
        Assert.Equal(2L, (long)(await count.ExecuteScalarAsync())!);
    }

    [Fact]
    public async Task Lost_update_is_rejected()
    {
        var (tenantId, operationId) = await SeedOperationAsync();
        var store = new OperationStore(TestConnString());
        var tenant = TenantContext.Create(tenantId);

        var results = await Task.WhenAll(Enumerable.Range(0, 2).Select(_ => Task.Run(async () =>
        {
            try
            {
                await store.TransitionAsync(tenant, operationId, 0, LifecycleDimension.Execution, "CREATED", "dispatch");
                return "ok";
            }
            catch (ConcurrencyException) { return "conflict"; }
        })));
        Assert.Equal(1, results.Count(r => r == "ok"));
        Assert.Equal(1, results.Count(r => r == "conflict"));
    }

    [Fact]
    public async Task Late_money_after_rejection_is_quarantined()
    {
        var (tenantId, operationId) = await SeedOperationAsync();
        var store = new OperationStore(TestConnString());
        var tenant = TenantContext.Create(tenantId);

        await store.TransitionAsync(tenant, operationId, 0, LifecycleDimension.Execution, "CREATED", "dispatch");
        await store.TransitionAsync(tenant, operationId, 1, LifecycleDimension.Execution, "IN_FLIGHT", "confirmed_rejection");
        var to = await store.TransitionAsync(tenant, operationId, 2, LifecycleDimension.Execution, "REJECTED", "late_success_evidence");
        Assert.Equal("QUARANTINED", to);
    }

    [Fact]
    public async Task Unmapped_provider_status_quarantines()
    {
        var (tenantId, operationId) = await SeedOperationAsync();
        var store = new OperationStore(TestConnString());
        var tenant = TenantContext.Create(tenantId);
        await store.TransitionAsync(tenant, operationId, 0, LifecycleDimension.Execution, "CREATED", "dispatch");
        await store.QuarantineAsync(tenant, operationId, 1, "unmapped provider status: WEIRD_STATUS");

        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using var cmd = new NpgsqlCommand(
            "SELECT execution_state FROM operation WHERE tenant_id=@t AND operation_id=@o", connection);
        cmd.Parameters.AddWithValue("t", tenantId);
        cmd.Parameters.AddWithValue("o", operationId);
        Assert.Equal("QUARANTINED", (string)(await cmd.ExecuteScalarAsync())!);
    }

    [Fact]
    public async Task Amount_settlement_dispute_dimensions_transition()
    {
        var (tenantId, operationId) = await SeedOperationAsync();
        var store = new OperationStore(TestConnString());
        var tenant = TenantContext.Create(tenantId);

        Assert.Equal("FULL", await store.TransitionAsync(tenant, operationId, 0, LifecycleDimension.Amount, "NONE", "capture_full"));
        Assert.Equal("PARTIAL_REFUND", await store.TransitionAsync(tenant, operationId, 1, LifecycleDimension.Amount, "FULL", "refund_partial"));
        Assert.Equal("PENDING", await store.TransitionAsync(tenant, operationId, 2, LifecycleDimension.Settlement, "NONE", "settlement_pending"));
        Assert.Equal("OPEN", await store.TransitionAsync(tenant, operationId, 3, LifecycleDimension.Dispute, "NONE", "dispute_opened"));
    }
}
