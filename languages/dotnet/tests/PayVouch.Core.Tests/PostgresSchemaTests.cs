using Npgsql;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P1.2-S2-U: mapping and validation tests (no database).</summary>
public class TenantContextTests
{
    [Fact]
    public void Create_rejects_empty_guid()
    {
        Assert.Throws<ArgumentException>(() => TenantContext.Create(Guid.Empty));
        var ok = TenantContext.Create(Guid.NewGuid());
        Assert.NotEqual(Guid.Empty, ok.TenantId);
    }

    [Fact]
    public void Migrator_accepts_a_migrations_directory()
    {
        var dir = Path.Combine(Path.GetTempPath(), "pv-mig-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(dir);
        File.WriteAllText(Path.Combine(dir, "0001_first.sql"), "SELECT 1;");
        var migrator = new PostgresMigrator("Host=unused", dir);
        Assert.NotNull(migrator);
        Directory.Delete(dir, true);
    }
}

/// <summary>T-P1.2-S2-I/S: real PostgreSQL constraint and permission tests.</summary>
public class PostgresSchemaTests : IAsyncLifetime
{
    private static string TestDbHost =>
        Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
        ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only;Maximum Pool Size=20";

    private const string TestDatabase = "payvouch_test";
    private const string MigrateDatabase = "payvouch_migrate_test";
    private static string AdminConnectionString => $"{TestDbHost};Database=postgres";

    private static string Conn(string db) => $"{TestDbHost};Database={db}";

    private static string MigrationsDir()
    {
        var dir = new DirectoryInfo(AppContext.BaseDirectory);
        while (dir is not null && !Directory.Exists(Path.Combine(dir.FullName, "database"))) dir = dir.Parent;
        return Path.Combine(dir!.FullName, "database", "migrations");
    }

    // Shared database: created and migrated once per test run. Tests use unique IDs.
    internal static readonly Lazy<Task> DbInit = new(InitializeSharedDatabaseAsync);

    private static async Task InitializeSharedDatabaseAsync()
    {
        await using var admin = new NpgsqlConnection(AdminConnectionString);
        await admin.OpenAsync();
        await using (var check = new NpgsqlCommand(
            "SELECT EXISTS (SELECT 1 FROM pg_database WHERE datname = @d)", admin))
        {
            check.Parameters.AddWithValue("d", TestDatabase);
            if (!(bool)(await check.ExecuteScalarAsync())!)
            {
                await using var create = new NpgsqlCommand($"CREATE DATABASE {TestDatabase}", admin);
                await create.ExecuteNonQueryAsync();
            }
        }
        // Always apply pending migrations (idempotent: only new versions run).
        await new PostgresMigrator(Conn(TestDatabase), MigrationsDir()).ApplyPendingAsync();
    }

    public async Task InitializeAsync() => await DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static async Task ExecAsync(string sql, string db, params (string Name, object Value)[] parameters)
    {
        await using var connection = new NpgsqlConnection(Conn(db));
        await connection.OpenAsync();
        await using var command = new NpgsqlCommand(sql, connection);
        foreach (var (name, value) in parameters) command.Parameters.AddWithValue(name, value);
        await command.ExecuteNonQueryAsync();
    }

    private sealed record Seed(Guid TenantA, Guid TenantB, Guid IntentId, Guid OperationId, string PublicRef);

    private static async Task<Seed> SeedAsync()
    {
        var seed = new Seed(Guid.NewGuid(), Guid.NewGuid(), Guid.NewGuid(), Guid.NewGuid(),
            "pv-" + Guid.NewGuid().ToString("N"));
        await ExecAsync("INSERT INTO tenant VALUES (@t, now()), (@t2, now())", TestDatabase,
            ("t", seed.TenantA), ("t2", seed.TenantB));
        await ExecAsync(
            "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) VALUES (@t,@i,1,100,'NGN','{}',decode(repeat('00',32),'hex'),1)",
            TestDatabase, ("t", seed.TenantA), ("i", seed.IntentId));
        await ExecAsync(
            "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,'CREATED')",
            TestDatabase, ("t", seed.TenantA), ("o", seed.OperationId), ("r", seed.PublicRef), ("i", seed.IntentId));
        return seed;
    }

    [Fact]
    public async Task Migrate_empty_database_then_rerun_is_a_noop()
    {
        await using (var admin = new NpgsqlConnection(AdminConnectionString))
        {
            await admin.OpenAsync();
            await using var drop = new NpgsqlCommand($"DROP DATABASE IF EXISTS {MigrateDatabase} WITH (FORCE)", admin);
            await drop.ExecuteNonQueryAsync();
            await using var create = new NpgsqlCommand($"CREATE DATABASE {MigrateDatabase}", admin);
            await create.ExecuteNonQueryAsync();
        }
        NpgsqlConnection.ClearAllPools();

        var first = await new PostgresMigrator(Conn(MigrateDatabase), MigrationsDir()).ApplyPendingAsync();
        Assert.Contains("0001_initial", first);
        var second = await new PostgresMigrator(Conn(MigrateDatabase), MigrationsDir()).ApplyPendingAsync();
        Assert.Empty(second);
    }

    [Fact]
    public async Task Duplicate_tenant_key_rejected_by_database()
    {
        var seed = await SeedAsync();
        var key = "k-" + Guid.NewGuid().ToString("N");
        await ExecAsync(
            "INSERT INTO idempotency_key(tenant_id,idem_key,fingerprint,operation_id) VALUES (@t,@k,'\\x01',@o)",
            TestDatabase, ("t", seed.TenantA), ("k", key), ("o", seed.OperationId));
        var ex = await Assert.ThrowsAsync<PostgresException>(() => ExecAsync(
            "INSERT INTO idempotency_key(tenant_id,idem_key,fingerprint,operation_id) VALUES (@t,@k,'\\x02',@o)",
            TestDatabase, ("t", seed.TenantA), ("k", key), ("o", seed.OperationId)));
        Assert.Equal("23505", ex.SqlState); // unique_violation
    }

    [Fact]
    public async Task Cross_tenant_reference_rejected_by_foreign_key()
    {
        var seed = await SeedAsync();
        var ex = await Assert.ThrowsAsync<PostgresException>(() => ExecAsync(
            "INSERT INTO idempotency_key(tenant_id,idem_key,fingerprint,operation_id) VALUES (@t,@k,'\\x01',@o)",
            TestDatabase, ("t", seed.TenantB), ("k", "k-" + Guid.NewGuid().ToString("N")), ("o", seed.OperationId)));
        Assert.Equal("23503", ex.SqlState); // foreign_key_violation
    }

    [Fact]
    public async Task Runtime_role_cannot_rewrite_history()
    {
        var seed = await SeedAsync();
        await ExecAsync(
            "INSERT INTO operation_event(tenant_id,operation_id,seq,event_type,schema_version,occurred_at,redacted_payload) VALUES (@t,@o,1,'created',1,now(),'{}')",
            TestDatabase, ("t", seed.TenantA), ("o", seed.OperationId));

        await using var connection = new NpgsqlConnection(Conn(TestDatabase));
        await connection.OpenAsync();
        await using var setRole = new NpgsqlCommand("SET ROLE payvouch_runtime", connection);
        await setRole.ExecuteNonQueryAsync();

        await using var update = new NpgsqlCommand(
            "UPDATE operation_event SET event_type='tampered' WHERE tenant_id=@t", connection);
        update.Parameters.AddWithValue("t", seed.TenantA);
        var ex = await Assert.ThrowsAsync<PostgresException>(() => update.ExecuteNonQueryAsync());
        Assert.Equal("42501", ex.SqlState); // insufficient_privilege

        await using var delete = new NpgsqlCommand(
            "DELETE FROM operation_event WHERE tenant_id=@t", connection);
        delete.Parameters.AddWithValue("t", seed.TenantA);
        ex = await Assert.ThrowsAsync<PostgresException>(() => delete.ExecuteNonQueryAsync());
        Assert.Equal("42501", ex.SqlState);
    }

    [Fact]
    public async Task Runtime_role_can_insert_events()
    {
        var seed = await SeedAsync();
        await using var connection = new NpgsqlConnection(Conn(TestDatabase));
        await connection.OpenAsync();
        await using var setRole = new NpgsqlCommand("SET ROLE payvouch_runtime", connection);
        await setRole.ExecuteNonQueryAsync();
        await using var insert = new NpgsqlCommand(
            "INSERT INTO operation_event(tenant_id,operation_id,seq,event_type,schema_version,occurred_at,redacted_payload) VALUES (@t,@o,1,'created',1,now(),'{}')",
            connection);
        insert.Parameters.AddWithValue("t", seed.TenantA);
        insert.Parameters.AddWithValue("o", seed.OperationId);
        Assert.Equal(1, await insert.ExecuteNonQueryAsync());
    }
}
