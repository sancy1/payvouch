using PayVouch.Core.Crypto;
using PayVouch.Providers;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P3.2-S1-U/I/S: key and crypto providers.</summary>
public class CryptoProviderTests
{
    [Fact]
    public async Task Software_provider_sign_verify_roundtrip()
    {
        using var provider = new SoftwareCryptoProvider();
        var data = System.Text.Encoding.UTF8.GetBytes("hello");
        var (signature, keyId, version) = await provider.SignAsync(data);
        Assert.True(await provider.VerifyAsync(data, signature, keyId, version));
        Assert.False(await provider.VerifyAsync(System.Text.Encoding.UTF8.GetBytes("tampered"), signature, keyId, version));
    }

    [Fact]
    public async Task Software_provider_encrypt_decrypt_roundtrip()
    {
        using var provider = new SoftwareCryptoProvider();
        var data = System.Text.Encoding.UTF8.GetBytes("secret");
        var obj = await provider.EncryptAsync(data);
        Assert.Equal("test-key", obj.Id);
        Assert.Equal(1, obj.KeyVersion);
        var decrypted = await provider.DecryptAsync(obj);
        Assert.Equal(data, decrypted);
    }

    [Fact]
    public async Task Rotation_and_revocation_pass()
    {
        using var provider = new SoftwareCryptoProvider();
        var data = System.Text.Encoding.UTF8.GetBytes("rotate me");
        var (sig1, keyId, v1) = await provider.SignAsync(data);

        // Rotate.
        var newKey = await provider.RotateAsync();
        Assert.Equal(2, newKey.Version);
        Assert.Equal("ACTIVE", newKey.State);

        // Old version still verifies (retired, not revoked).
        Assert.True(await provider.VerifyAsync(data, sig1, keyId, v1));

        // New version signs.
        var (sig2, _, v2) = await provider.SignAsync(data);
        Assert.Equal(2, v2);
        Assert.True(await provider.VerifyAsync(data, sig2, keyId, v2));

        // Revoke old version: no longer verifies.
        await provider.RevokeAsync(keyId, v1);
        Assert.False(await provider.VerifyAsync(data, sig1, keyId, v1));

        // List keys shows states.
        var keys = await provider.ListKeysAsync();
        Assert.Contains(keys, k => k.Version == 1 && k.State == "REVOKED");
        Assert.Contains(keys, k => k.Version == 2 && k.State == "ACTIVE");
    }

    [Fact]
    public async Task Key_id_and_version_on_protected_objects()
    {
        using var provider = new SoftwareCryptoProvider("my-key");
        var obj = await provider.EncryptAsync(System.Text.Encoding.UTF8.GetBytes("x"));
        Assert.Equal("my-key", obj.Id);
        Assert.Equal(1, obj.KeyVersion);
    }

    [Fact]
    public async Task Cloud_kms_provider_roundtrip()
    {
        var client = new FakeKmsClient();
        var provider = new CloudKmsCryptoProvider(client, "kms-key");
        var data = System.Text.Encoding.UTF8.GetBytes("kms data");
        var (signature, keyId, version) = await provider.SignAsync(data);
        Assert.Equal("kms-key", keyId);
        Assert.True(await provider.VerifyAsync(data, signature, keyId, version));

        var obj = await provider.EncryptAsync(data);
        var decrypted = await provider.DecryptAsync(obj);
        Assert.Equal(data, decrypted);
    }

    [Fact]
    public async Task Cloud_kms_outage_throws_not_silent()
    {
        var client = new FakeKmsClient { Outage = true };
        var provider = new CloudKmsCryptoProvider(client, "kms-key");
        await Assert.ThrowsAsync<InvalidOperationException>(() => provider.SignAsync(System.Text.Encoding.UTF8.GetBytes("x")));
    }

    [Fact]
    public async Task Cloud_kms_rotation()
    {
        var client = new FakeKmsClient();
        var provider = new CloudKmsCryptoProvider(client, "kms-key");
        var key1 = await provider.RotateAsync();
        var key2 = await provider.RotateAsync();
        Assert.Equal(2, key1.Version);
        Assert.Equal(3, key2.Version);
    }
}
