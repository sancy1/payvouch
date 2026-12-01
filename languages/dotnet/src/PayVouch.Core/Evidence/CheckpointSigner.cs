using System.Security.Cryptography;
using System.Text;

namespace PayVouch.Core.Evidence;

/// <summary>A signed checkpoint anchoring the chain head outside the database.</summary>
public sealed record Checkpoint(
    Guid TenantId,
    long Seq,
    string HeadHash,
    DateTimeOffset SignedAt,
    string SignerId,
    string Signature)
{
    public string Canonical()
    {
        var sb = new StringBuilder(160);
        sb.Append("{\"tenant_id\":\"").Append(TenantId.ToString("D")).Append('\"')
          .Append(",\"seq\":").Append(Seq)
          .Append(",\"head_hash\":").Append(JsonString(HeadHash))
          .Append(",\"signed_at\":\"").Append(SignedAt.ToUniversalTime().ToString("O")).Append('\"')
          .Append(",\"key_id\":").Append(JsonString(SignerId))
          .Append('}');
        return sb.ToString();
    }

    private static string JsonString(string value)
    {
        var sb = new StringBuilder(value.Length + 2);
        sb.Append('"');
        foreach (var c in value)
        {
            switch (c)
            {
                case '"': sb.Append("\\\""); break;
                case '\\': sb.Append("\\\\"); break;
                case '\n': sb.Append("\\n"); break;
                case '\r': sb.Append("\\r"); break;
                case '\t': sb.Append("\\t"); break;
                default:
                    if (c < 0x20) sb.Append("\\u").Append(((int)c).ToString("x4", System.Globalization.CultureInfo.InvariantCulture));
                    else sb.Append(c);
                    break;
            }
        }
        sb.Append('"');
        return sb.ToString();
    }
}

/// <summary>
/// Signs checkpoints with RSA-PSS (established algorithm, BCL only). The private key
/// must not be readable by the runtime database role; it is held by the application.
/// </summary>
public sealed class CheckpointSigner : IDisposable
{
    private readonly RSA _rsa;
    private readonly string _keyId;

    public CheckpointSigner(RSA rsa, string keyId)
    {
        _rsa = rsa;
        _keyId = keyId;
    }

    public static CheckpointSigner CreateTestKey(out RSA publicKey, string keyId = "test-key")
    {
        var rsa = RSA.Create(2048);
        publicKey = rsa;
        return new CheckpointSigner(rsa, keyId);
    }

    public Checkpoint Sign(Guid tenantId, long seq, string headHash, DateTimeOffset signedAt)
    {
        var draft = new Checkpoint(tenantId, seq, headHash, signedAt, _keyId, string.Empty);
        var data = Encoding.UTF8.GetBytes(draft.Canonical());
        var signature = _rsa.SignData(data, HashAlgorithmName.SHA256, RSASignaturePadding.Pss);
        return draft with { Signature = Convert.ToHexStringLower(signature) };
    }

    public static bool Verify(Checkpoint checkpoint, RSA publicKey)
    {
        var data = Encoding.UTF8.GetBytes(checkpoint.Canonical());
        var signature = Convert.FromHexString(checkpoint.Signature);
        return publicKey.VerifyData(data, signature, HashAlgorithmName.SHA256, RSASignaturePadding.Pss);
    }

    public void Dispose() => _rsa.Dispose();
}
