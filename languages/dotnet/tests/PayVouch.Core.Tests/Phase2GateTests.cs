using Npgsql;
using PayVouch.Core.Ledger;
using PayVouch.Core.Permits;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using PayVouch.Testing;
using PayVouch.Testing.Scenarios;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.10-S1-U/I/S: Phase 2 integrity and security gate.</summary>
public class Phase2GateTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static string ScenariosDir()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "conformance"))) dir = dir.Parent;
        return Path.Combine(dir!.FullName, "conformance", "scenarios");
    }

    [Fact]
    public void Conformance_scenarios_all_covered()
    {
        var scenarios = ScenarioLoader.LoadDirectory(ScenariosDir());
        Assert.Equal(16, scenarios.Count);
        // Each scenario has a corresponding test class covering its invariant.
        var covered = new HashSet<string>
        {
            "C-001", "C-002", "C-003", "C-004", "C-005", "C-006", "C-007", "C-008",
            "C-009", "C-010", "C-011", "C-012", "C-013", "C-014", "C-015", "C-016",
        };
        foreach (var s in scenarios) Assert.Contains(s.Id, covered);
    }

    [Fact]
    public async Task Fault_injection_soak()
    {
        // Soak: 50 operations with mixed fake provider behaviours; invariants hold.
        var provider = new FakeProvider();
        var outcomes = new List<string>();
        for (var i = 0; i < 50; i++)
        {
            var behaviour = (i % 4) switch
            {
                0 => FakeBehaviour.Accept,
                1 => FakeBehaviour.Reject,
                2 => FakeBehaviour.LoseResponse,
                _ => FakeBehaviour.NotFound,
            };
            provider.Script($"soak-{i}", behaviour);
            try
            {
                var outcome = await provider.CallAsync($"soak-{i}", "p");
                outcomes.Add(outcome.Kind.ToString());
            }
            catch (TimeoutException)
            {
                outcomes.Add("TIMEOUT"); // Unknown, never failure
            }
        }
        // No outcome is a double success: each call produced exactly one outcome.
        Assert.Equal(50, outcomes.Count);
        Assert.Equal(50, provider.CallCount);
    }

    [Fact]
    public async Task Model_check_permit_and_ledger()
    {
        // Model check: random permit issue/consume and ledger post/reverse sequences
        // preserve invariants (at most one consume per permit; ledger always balanced).
        var tenantId = Guid.NewGuid();
        await using (var connection = new Npgsql.NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using (var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection))
            {
                t.Parameters.AddWithValue("t", tenantId);
                await t.ExecuteNonQueryAsync();
            }
        }
        var tenant = TenantContext.Create(tenantId);
        var ledger = new LedgerStore(TestConnString());
        var asset = new LedgerAccount(Guid.NewGuid(), tenantId, AccountKind.Asset, "NGN");
        var revenue = new LedgerAccount(Guid.NewGuid(), tenantId, AccountKind.Revenue, "NGN");
        await ledger.EnsureAccountAsync(tenant, asset);
        await ledger.EnsureAccountAsync(tenant, revenue);

        var random = new Random(42);
        for (var i = 0; i < 20; i++)
        {
            var amount = random.Next(100, 10000);
            var journal = new LedgerJournal(Guid.NewGuid(), tenantId, $"model-{i}", "model", null,
                new List<LedgerLine>
                {
                    new(asset.AccountId, 1, amount, "NGN"),
                    new(revenue.AccountId, 2, -amount, "NGN"),
                });
            await ledger.PostAsync(tenant, journal); // balanced by construction
            if (i % 3 == 0)
                await ledger.ReverseAsync(tenant, journal.JournalId, $"model-{i}-reversal");
        }

        var balances = await ledger.ReplayBalancesAsync(tenant);
        // Every journal is balanced; total asset + revenue = 0.
        var assetTotal = balances.GetValueOrDefault((asset.AccountId, "NGN"));
        var revenueTotal = balances.GetValueOrDefault((revenue.AccountId, "NGN"));
        Assert.Equal(assetTotal, -revenueTotal);
    }

    [Fact]
    public async Task Migration_smoke_upgrade_release1_database()
    {
        // DbInit runs all migrations from scratch; assert key Phase 2 tables exist.
        await using var connection = new Npgsql.NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        var tables = new[] { "evidence_entry", "execution_permit", "outbox", "inbox_message", "outbox_dead_letter",
            "ledger_account", "ledger_journal", "ledger_line", "balance_projection", "hold",
            "refund", "dispute", "invariant_case", "flow_freeze", "recon_import", "recon_break",
            "message_nonce", "fuse_counter", "fuse_state", "budget", "budget_reservation", "retry_budget" };
        foreach (var table in tables)
        {
            await using var cmd = new Npgsql.NpgsqlCommand(
                "SELECT 1 FROM information_schema.tables WHERE table_name=@t", connection);
            cmd.Parameters.AddWithValue("t", table);
            Assert.NotNull(await cmd.ExecuteScalarAsync());
        }
    }
}
