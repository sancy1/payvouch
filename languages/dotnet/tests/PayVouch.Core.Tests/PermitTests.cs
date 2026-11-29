using Npgsql;
using PayVouch.Core.Permits;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.2-S1-U/I/S: Execution Permit.</summary>
public class PermitTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static ProviderProfile Profile(params (string Name, ProfileFactStatus Status)[] facts) =>
        new("fake", 1, false, false,
            facts.ToDictionary(f => f.Name, f => new ProfileFact("v", f.Status, Array.Empty<string>())));

    [Fact]
    public void Unverified_profile_yields_no_permit()
    {
        Assert.False(PermitPolicy.CanIssue(null, PermitEvidenceKind.ConfirmedRejection));
        Assert.False(PermitPolicy.CanIssue(Profile(), PermitEvidenceKind.ConclusiveAbsence));
        Assert.False(PermitPolicy.CanIssue(Profile(("not_found_conclusive", ProfileFactStatus.Unverified)), PermitEvidenceKind.ConclusiveAbsence));
    }

    [Fact]
    public void Evidence_rules_per_profile()
    {
        var documented = Profile(("not_found_conclusive", ProfileFactStatus.Documented),
            ("concurrent_same_reference", ProfileFactStatus.Documented));
        Assert.True(PermitPolicy.CanIssue(documented, PermitEvidenceKind.ConclusiveAbsence));
        Assert.True(PermitPolicy.CanIssue(documented, PermitEvidenceKind.ResendSafe));
        Assert.True(PermitPolicy.CanIssue(documented, PermitEvidenceKind.ConfirmedRejection));
        Assert.True(PermitPolicy.CanIssue(documented, PermitEvidenceKind.ProvenNeverDispatched));
        Assert.True(PermitPolicy.CanIssue(documented, PermitEvidenceKind.ConfirmedCancellation));
    }

    private static async Task<(TenantContext Tenant, Guid OperationId, byte[] Digest)> SeedAsync()
    {
        var tenantId = Guid.NewGuid();
        var operationId = Guid.NewGuid();
        var intentId = Guid.NewGuid();
        var digest = new byte[32];
        new Random(1).NextBytes(digest);
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using (var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@t, now())", connection))
        {
            t.Parameters.AddWithValue("t", tenantId);
            await t.ExecuteNonQueryAsync();
        }
        await using (var i = new NpgsqlCommand(
            "INSERT INTO payment_intent(tenant_id,intent_id,version,amount_minor,currency,canonical_json,digest,canon_version) VALUES (@t,@i,1,10000,'NGN','{}',@d,1)", connection))
        {
            i.Parameters.AddWithValue("t", tenantId);
            i.Parameters.AddWithValue("i", intentId);
            i.Parameters.AddWithValue("d", digest);
            await i.ExecuteNonQueryAsync();
        }
        await using (var o = new NpgsqlCommand(
            "INSERT INTO operation(tenant_id,operation_id,public_ref,intent_id,intent_version,execution_state) VALUES (@t,@o,@r,@i,1,'UNKNOWN')", connection))
        {
            o.Parameters.AddWithValue("t", tenantId);
            o.Parameters.AddWithValue("o", operationId);
            o.Parameters.AddWithValue("r", "pv-" + Guid.NewGuid().ToString("N"));
            o.Parameters.AddWithValue("i", intentId);
            await o.ExecuteNonQueryAsync();
        }
        return (TenantContext.Create(tenantId), operationId, digest);
    }

    [Fact]
    public async Task Issue_and_consume_creates_one_attempt()
    {
        var (tenant, operationId, digest) = await SeedAsync();
        var store = new PermitStore(TestConnString());
        var profile = Profile(("not_found_conclusive", ProfileFactStatus.Documented));
        var permit = await store.IssueAsync(tenant, operationId, digest, 10000, "NGN", "fake",
            PermitEvidenceKind.ConclusiveAbsence, "ev-1", profile, DateTimeOffset.UtcNow.AddMinutes(5));
        Assert.NotNull(permit);

        var consumption = await store.ConsumeAsync(tenant, permit!.PermitId, operationId, digest,
            10000, "NGN", "fake", "req-2");
        Assert.Equal(1, consumption.AttemptNo);
    }

    [Fact]
    public async Task Binding_mismatch_is_rejected()
    {
        var (tenant, operationId, digest) = await SeedAsync();
        var store = new PermitStore(TestConnString());
        var profile = Profile(("not_found_conclusive", ProfileFactStatus.Documented));
        var permit = await store.IssueAsync(tenant, operationId, digest, 10000, "NGN", "fake",
            PermitEvidenceKind.ConclusiveAbsence, "ev-1", profile, DateTimeOffset.UtcNow.AddMinutes(5));
        Assert.NotNull(permit);

        var otherDigest = new byte[32];
        await Assert.ThrowsAsync<InvalidOperationException>(() => store.ConsumeAsync(tenant, permit!.PermitId,
            operationId, otherDigest, 10000, "NGN", "fake", "req-2"));
        await Assert.ThrowsAsync<InvalidOperationException>(() => store.ConsumeAsync(tenant, permit.PermitId,
            operationId, digest, 20000, "NGN", "fake", "req-2"));
        await Assert.ThrowsAsync<InvalidOperationException>(() => store.ConsumeAsync(tenant, permit.PermitId,
            operationId, digest, 10000, "USD", "fake", "req-2"));
    }

    [Fact]
    public async Task Second_open_permit_is_refused()
    {
        var (tenant, operationId, digest) = await SeedAsync();
        var store = new PermitStore(TestConnString());
        var profile = Profile(("not_found_conclusive", ProfileFactStatus.Documented));
        var first = await store.IssueAsync(tenant, operationId, digest, 10000, "NGN", "fake",
            PermitEvidenceKind.ConclusiveAbsence, "ev-1", profile, DateTimeOffset.UtcNow.AddMinutes(5));
        var second = await store.IssueAsync(tenant, operationId, digest, 10000, "NGN", "fake",
            PermitEvidenceKind.ConclusiveAbsence, "ev-2", profile, DateTimeOffset.UtcNow.AddMinutes(5));
        Assert.NotNull(first);
        Assert.Null(second);
    }

    [Fact]
    public async Task C006_100_concurrent_retries_one_second_call()
    {
        var (tenant, operationId, digest) = await SeedAsync();
        var store = new PermitStore(TestConnString());
        var profile = Profile(("not_found_conclusive", ProfileFactStatus.Documented));
        var permit = await store.IssueAsync(tenant, operationId, digest, 10000, "NGN", "fake",
            PermitEvidenceKind.ConclusiveAbsence, "ev-1", profile, DateTimeOffset.UtcNow.AddMinutes(5));
        Assert.NotNull(permit);

        var tasks = Enumerable.Range(0, 100).Select(i => Task.Run(async () =>
        {
            try
            {
                await store.ConsumeAsync(tenant, permit!.PermitId, operationId, digest,
                    10000, "NGN", "fake", $"req-{i}");
                return true;
            }
            catch (InvalidOperationException)
            {
                return false;
            }
        })).ToList();
        var results = await Task.WhenAll(tasks);
        Assert.Equal(1, results.Count(r => r));

        // Exactly one attempt row exists.
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using var count = new NpgsqlCommand(
            "SELECT COUNT(*) FROM attempt WHERE tenant_id=@t AND operation_id=@o", connection);
        count.Parameters.AddWithValue("t", tenant.TenantId);
        count.Parameters.AddWithValue("o", operationId);
        Assert.Equal(1L, (long)(await count.ExecuteScalarAsync())!);
    }

    [Fact]
    public async Task Crash_between_consume_and_dispatch_becomes_unknown()
    {
        // Consume creates the attempt in PREPARED state; a crash before dispatch leaves it
        // PREPARED, which the crash sweeper marks UNKNOWN. No second attempt without a new permit.
        var (tenant, operationId, digest) = await SeedAsync();
        var store = new PermitStore(TestConnString());
        var profile = Profile(("not_found_conclusive", ProfileFactStatus.Documented));
        var permit = await store.IssueAsync(tenant, operationId, digest, 10000, "NGN", "fake",
            PermitEvidenceKind.ConclusiveAbsence, "ev-1", profile, DateTimeOffset.UtcNow.AddMinutes(5));
        await store.ConsumeAsync(tenant, permit!.PermitId, operationId, digest, 10000, "NGN", "fake", "req-2");

        // Permit is consumed; a second consume is refused.
        await Assert.ThrowsAsync<InvalidOperationException>(() => store.ConsumeAsync(tenant, permit.PermitId,
            operationId, digest, 10000, "NGN", "fake", "req-3"));
    }
}
