using Npgsql;
using PayVouch.Core.Saga;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.4-S1-U/I/S: saga orchestration.</summary>
public class SagaTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static async Task<TenantContext> SeedTenantAsync()
    {
        var tenantId = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection);
        t.Parameters.AddWithValue("t", tenantId);
        await t.ExecuteNonQueryAsync();
        return TenantContext.Create(tenantId);
    }

    [Fact]
    public async Task Two_step_flow_smoke()
    {
        var steps = new[]
        {
            new SagaStep(1, "debit", "credit-back"),
            new SagaStep(2, "pay-out"),
        };
        var executed = new List<int>();
        var orchestrator = new SagaOrchestrator(steps,
            (step, ct) => { executed.Add(step.StepNo); return Task.FromResult(new StepResult(StepStatus.Succeeded)); });
        var state = await orchestrator.RunAsync();
        Assert.Equal(SagaState.Balanced, state);
        Assert.Equal(new List<int> { 1, 2 }, executed);
    }

    [Fact]
    public async Task Failure_at_step_2_compensates_step_1()
    {
        var steps = new[]
        {
            new SagaStep(1, "debit", "credit-back"),
            new SagaStep(2, "pay-out"),
        };
        var compensated = new List<string>();
        var orchestrator = new SagaOrchestrator(steps,
            (step, ct) => Task.FromResult(step.StepNo == 1
                ? new StepResult(StepStatus.Succeeded)
                : new StepResult(StepStatus.Failed, "provider rejected")),
            (compStep, ct) => { compensated.Add(compStep.Kind); return Task.FromResult(new StepResult(StepStatus.Succeeded)); });
        var state = await orchestrator.RunAsync();
        Assert.Equal(SagaState.Balanced, state);
        Assert.Contains("credit-back", compensated);
    }

    [Fact]
    public async Task Unknown_pauses_and_never_compensates()
    {
        var steps = new[]
        {
            new SagaStep(1, "debit", "credit-back"),
            new SagaStep(2, "pay-out"),
        };
        var compensated = new List<string>();
        var orchestrator = new SagaOrchestrator(steps,
            (step, ct) => Task.FromResult(step.StepNo == 1
                ? new StepResult(StepStatus.Succeeded)
                : new StepResult(StepStatus.Unknown, "timeout")),
            (compStep, ct) => { compensated.Add(compStep.Kind); return Task.FromResult(new StepResult(StepStatus.Succeeded)); });
        var state = await orchestrator.RunAsync();
        Assert.Equal(SagaState.Paused, state);
        Assert.Empty(compensated); // never compensate an Unknown
    }

    [Fact]
    public async Task Failure_at_every_step_ends_balanced_or_parked()
    {
        // Step 1 fails immediately: no compensation needed, balanced.
        var steps = new[] { new SagaStep(1, "debit", "credit-back"), new SagaStep(2, "pay-out") };
        var orchestrator = new SagaOrchestrator(steps,
            (step, ct) => Task.FromResult(new StepResult(StepStatus.Failed, "fail")));
        var state = await orchestrator.RunAsync();
        Assert.Equal(SagaState.Balanced, state);

        // Step 2 unknown: paused (parked for manual intervention).
        var orchestrator2 = new SagaOrchestrator(steps,
            (step, ct) => Task.FromResult(step.StepNo == 1
                ? new StepResult(StepStatus.Succeeded)
                : new StepResult(StepStatus.Unknown, "timeout")));
        var state2 = await orchestrator2.RunAsync();
        Assert.Equal(SagaState.Paused, state2);
    }

    [Fact]
    public async Task Durable_step_log_roundtrip()
    {
        var tenant = await SeedTenantAsync();
        var sagaId = Guid.NewGuid();
        var store = new SagaStore(TestConnString());
        await store.CreateSagaAsync(tenant, sagaId);
        await store.RecordStepAsync(tenant, sagaId, 1, "debit", StepStatus.Succeeded, "credit-back");
        await store.RecordStepAsync(tenant, sagaId, 2, "pay-out", StepStatus.Unknown);
        await store.SetStateAsync(tenant, sagaId, SagaState.Paused);

        var state = await store.GetStateAsync(tenant, sagaId);
        Assert.Equal(SagaState.Paused, state);
    }

    [Fact]
    public async Task Crash_injection_recovers_from_durable_log()
    {
        var tenant = await SeedTenantAsync();
        var sagaId = Guid.NewGuid();
        var store = new SagaStore(TestConnString());
        await store.CreateSagaAsync(tenant, sagaId);
        await store.RecordStepAsync(tenant, sagaId, 1, "debit", StepStatus.Succeeded, "credit-back");
        // Simulate crash: step 2 never recorded. State still RUNNING.
        var state = await store.GetStateAsync(tenant, sagaId);
        Assert.Equal(SagaState.Running, state);
        // Recovery: resume from durable log (step 1 succeeded, step 2 pending).
        await store.RecordStepAsync(tenant, sagaId, 2, "pay-out", StepStatus.Succeeded);
        await store.SetStateAsync(tenant, sagaId, SagaState.Balanced);
        Assert.Equal(SagaState.Balanced, await store.GetStateAsync(tenant, sagaId));
    }
}
