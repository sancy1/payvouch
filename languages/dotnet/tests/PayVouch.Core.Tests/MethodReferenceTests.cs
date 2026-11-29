using Npgsql;
using PayVouch.Core.Storage;
using PayVouch.Providers;
using PayVouch.Storage.PostgreSql;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.2-S2-U/I/S: tokenisation and method references.</summary>
public class MethodReferenceTests : IAsyncLifetime
{
    public async Task InitializeAsync() => await PostgresSchemaTests.DbInit.Value;
    public Task DisposeAsync() => Task.CompletedTask;

    private static string TestConnString()
    {
        var host = Environment.GetEnvironmentVariable("PAYVOUCH_TEST_DB")
            ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only";
        return $"{host};Database=payvouch_test;Maximum Pool Size=250";
    }

    private static async Task<(TenantContext A, TenantContext B)> SeedTwoTenantsAsync()
    {
        var a = Guid.NewGuid();
        var b = Guid.NewGuid();
        await using var connection = new NpgsqlConnection(TestConnString());
        await connection.OpenAsync();
        await using (var t = new NpgsqlCommand("INSERT INTO tenant VALUES (@a, now()), (@b, now())", connection))
        {
            t.Parameters.AddWithValue("a", a);
            t.Parameters.AddWithValue("b", b);
            await t.ExecuteNonQueryAsync();
        }
        return (TenantContext.Create(a), TenantContext.Create(b));
    }

    [Fact]
    public async Task Opaque_reference_created_and_resolved()
    {
        var (a, _) = await SeedTwoTenantsAsync();
        using var crypto = new SoftwareCryptoProvider();
        var store = new MethodReferenceStore(TestConnString(), crypto);
        var referenceId = await store.CreateAsync(a, "paystack", "tok_abc123");
        Assert.StartsWith("pmr_", referenceId);

        var resolved = await store.ResolveAsync(a, referenceId);
        Assert.NotNull(resolved);
        Assert.Equal("paystack", resolved!.Value.Provider);
        Assert.Equal("tok_abc123", resolved.Value.Token);
    }

    [Fact]
    public async Task Token_use_is_tenant_checked()
    {
        var (a, b) = await SeedTwoTenantsAsync();
        using var crypto = new SoftwareCryptoProvider();
        var store = new MethodReferenceStore(TestConnString(), crypto);
        var referenceId = await store.CreateAsync(a, "paystack", "tok_secret");

        // Tenant B cannot resolve tenant A's reference.
        Assert.Null(await store.ResolveAsync(b, referenceId));
        // Tenant B cannot revoke it.
        Assert.False(await store.RevokeAsync(b, referenceId));
    }

    [Fact]
    public async Task Revocation_and_deletion()
    {
        var (a, _) = await SeedTwoTenantsAsync();
        using var crypto = new SoftwareCryptoProvider();
        var store = new MethodReferenceStore(TestConnString(), crypto);
        var referenceId = await store.CreateAsync(a, "paystack", "tok_rev");

        Assert.True(await store.RevokeAsync(a, referenceId));
        Assert.Null(await store.ResolveAsync(a, referenceId)); // revoked

        var referenceId2 = await store.CreateAsync(a, "paystack", "tok_del");
        Assert.True(await store.DeleteAsync(a, referenceId2));
        Assert.Null(await store.ResolveAsync(a, referenceId2)); // deleted
    }

    [Fact]
    public async Task Pay_with_stored_test_reference_smoke()
    {
        var (a, _) = await SeedTwoTenantsAsync();
        using var crypto = new SoftwareCryptoProvider();
        var store = new MethodReferenceStore(TestConnString(), crypto);
        var referenceId = await store.CreateAsync(a, "fake", "fake_token_1");
        var resolved = await store.ResolveAsync(a, referenceId);
        Assert.NotNull(resolved);
        Assert.Equal("fake", resolved!.Value.Provider);
    }

    [Fact]
    public void Incompatible_provider_fails_clearly()
    {
        var hosted = new DefaultHostedFields();
        Assert.Throws<InvalidOperationException>(() => hosted.GetConfig("unknown-provider"));
        Assert.Equal("paystack", hosted.GetConfig("paystack").Provider);
    }

    [Fact]
    public void No_card_data_reaches_server()
    {
        // MethodReferenceStore API accepts only opaque tokens, never PAN/CVV.
        var methods = typeof(MethodReferenceStore).GetMethods();
        foreach (var method in methods)
        {
            foreach (var p in method.GetParameters())
            {
                var name = (p.Name ?? "").ToLowerInvariant();
                Assert.DoesNotContain("card", name);
                Assert.DoesNotContain("cvv", name);
                Assert.DoesNotContain("pan", name);
                Assert.DoesNotContain("pin", name);
            }
        }
    }
}
