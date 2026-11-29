using System.Security.Cryptography;
using Npgsql;
using PayVouch.Core.Evidence;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.1-S1-U/I/S: tamper-evident evidence log and signed checkpoints.</summary>
public class EvidenceLogTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static async Task<TenantContext> NewTenantAsync()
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
    public void Chain_and_verify_unit()
    {
        var tenant = Guid.NewGuid();
        var e1 = EvidenceEntry.Create(1, tenant, "op.created", 1, DateTimeOffset.UtcNow, DateTimeOffset.UtcNow, "{}", EvidenceEntry.GenesisHash);
        var e2 = EvidenceEntry.Create(2, tenant, "op.succeeded", 1, DateTimeOffset.UtcNow, DateTimeOffset.UtcNow, "{}", e1.EntryHash);
        var result = EvidenceChain.Verify([e1, e2]);
        Assert.Equal(VerifyStatus.Ok, result.Status);
    }

    [Fact]
    public async Task Append_and_verify_on_real_storage()
    {
        var tenant = await NewTenantAsync();
        var log = new PostgresEvidenceLog(TestConnString());
        await log.AppendAsync(tenant, "op.created", "{\"a\":1}");
        await log.AppendAsync(tenant, "op.succeeded", "{\"a\":2}");
        var result = await log.VerifyAsync(tenant);
        Assert.Equal(VerifyStatus.Ok, result.Status);
    }

    [Fact]
    public async Task Edit_is_detected()
    {
        var tenant = await NewTenantAsync();
        var log = new PostgresEvidenceLog(TestConnString());
        await log.AppendAsync(tenant, "op.created", "{\"a\":1}");
        await log.AppendAsync(tenant, "op.succeeded", "{\"a\":2}");
        // Tamper directly as superuser (runtime role cannot).
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using var cmd = new NpgsqlCommand(
                "UPDATE evidence_entry SET redacted_payload='{\"a\":999}' WHERE tenant_id=@t AND seq=1", connection);
            cmd.Parameters.AddWithValue("t", tenant.TenantId);
            await cmd.ExecuteNonQueryAsync();
        }
        var result = await log.VerifyAsync(tenant);
        Assert.Equal(VerifyStatus.Tampered, result.Status);
        Assert.Equal(1, result.FirstBadSeq);
    }

    [Fact]
    public async Task Delete_is_detected()
    {
        var tenant = await NewTenantAsync();
        var log = new PostgresEvidenceLog(TestConnString());
        await log.AppendAsync(tenant, "op.created", "{}");
        await log.AppendAsync(tenant, "op.succeeded", "{}");
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using var cmd = new NpgsqlCommand(
                "DELETE FROM evidence_entry WHERE tenant_id=@t AND seq=1", connection);
            cmd.Parameters.AddWithValue("t", tenant.TenantId);
            await cmd.ExecuteNonQueryAsync();
        }
        var result = await log.VerifyAsync(tenant);
        Assert.Equal(VerifyStatus.Tampered, result.Status);
    }

    [Fact]
    public async Task Reorder_is_detected()
    {
        var tenant = await NewTenantAsync();
        var log = new PostgresEvidenceLog(TestConnString());
        await log.AppendAsync(tenant, "op.created", "{}");
        await log.AppendAsync(tenant, "op.succeeded", "{}");
        var entries = await log.ReadAsync(tenant);
        // Simulate a reorder attack: swap the hash linkage between the two entries.
        var tampered = new List<EvidenceEntry>
        {
            entries[0] with { PrevHash = entries[1].EntryHash },
            entries[1] with { PrevHash = entries[0].EntryHash },
        };
        var result = EvidenceChain.Verify(tampered);
        Assert.Equal(VerifyStatus.Tampered, result.Status);
    }

    [Fact]
    public async Task Whole_chain_replacement_detected_against_checkpoint()
    {
        var tenant = await NewTenantAsync();
        var log = new PostgresEvidenceLog(TestConnString());
        await log.AppendAsync(tenant, "op.created", "{}");
        var entries = await log.ReadAsync(tenant);
        var head = entries[^1].EntryHash;

        // Sign a checkpoint and store it outside the database.
        using var signer = CheckpointSigner.CreateTestKey(out var publicKey);
        var checkpoint = signer.Sign(tenant.TenantId, 1, head, DateTimeOffset.UtcNow);
        var store = new FileCheckpointStore(Path.Combine(Path.GetTempPath(), "pv-checkpoints-" + Guid.NewGuid().ToString("N")));
        store.Save(checkpoint);

        // Replace the whole chain with a freshly computed valid chain (different head).
        await using (var connection = new NpgsqlConnection(TestConnString()))
        {
            await connection.OpenAsync();
            await using var cmd = new NpgsqlCommand("DELETE FROM evidence_entry WHERE tenant_id=@t", connection);
            cmd.Parameters.AddWithValue("t", tenant.TenantId);
            await cmd.ExecuteNonQueryAsync();
        }
        await log.AppendAsync(tenant, "op.created", "{}"); // new chain, seq=1, different payload hash? same payload -> same hash
        // Force a different head by appending a second entry.
        await log.AppendAsync(tenant, "op.succeeded", "{}");

        var result = await log.VerifyAsync(tenant, store, publicKey);
        // Chain itself is valid, but head differs from checkpoint -> tampered.
        Assert.Equal(VerifyStatus.Tampered, result.Status);
        Assert.Equal("chain head does not match checkpoint", result.Reason);
    }

    [Fact]
    public void Checkpoint_signature_verifies()
    {
        using var signer = CheckpointSigner.CreateTestKey(out var publicKey);
        var cp = signer.Sign(Guid.NewGuid(), 1, EvidenceEntry.GenesisHash, DateTimeOffset.UtcNow);
        Assert.True(CheckpointSigner.Verify(cp, publicKey));
        var tampered = cp with { HeadHash = new string('a', 64) };
        Assert.False(CheckpointSigner.Verify(tampered, publicKey));
    }
}
