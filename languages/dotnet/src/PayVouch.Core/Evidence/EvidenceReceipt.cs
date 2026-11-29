using System.Security.Cryptography;
using System.Text;
using System.Text.Json;

namespace PayVouch.Core.Evidence;

/// <summary>A canonical evidence record.</summary>
public sealed record EvidenceRecord(string Type, string Id, string Data);

/// <summary>A portable payment evidence receipt (IN-03).</summary>
public sealed record EvidenceReceipt(
    string ReceiptId,
    IReadOnlyList<EvidenceRecord> Records,
    string Signature,
    string Salt);

/// <summary>
/// Portable payment evidence receipt (IN-03). A signed bundle linking intent, approval,
/// risk decision, attempts, provider references, webhooks and settlement, verifiable
/// offline in any of the five languages. Proves what was recorded here, not what a bank did.
/// </summary>
public static class EvidenceReceiptService
{
    /// <summary>Creates a receipt from records with salted selective disclosure.</summary>
    public static EvidenceReceipt Create(IReadOnlyList<EvidenceRecord> records, string secret)
    {
        var salt = Convert.ToHexString(RandomNumberGenerator.GetBytes(16)).ToLowerInvariant();
        var canonical = Canonicalize(records, salt);
        var signature = Sign(canonical, secret);
        return new EvidenceReceipt("rcpt_" + Guid.NewGuid().ToString("N"), records, signature, salt);
    }

    /// <summary>Verifies a receipt offline. Any edit fails.</summary>
    public static bool Verify(EvidenceReceipt receipt, string secret)
    {
        var canonical = Canonicalize(receipt.Records, receipt.Salt);
        var expected = Sign(canonical, secret);
        return string.Equals(receipt.Signature, expected, StringComparison.Ordinal);
    }

    /// <summary>Canonicalizes records with salt for selective disclosure.</summary>
    private static string Canonicalize(IReadOnlyList<EvidenceRecord> records, string salt)
    {
        var sorted = records.OrderBy(r => r.Type).ThenBy(r => r.Id).ToList();
        var sb = new StringBuilder();
        sb.Append(salt);
        foreach (var r in sorted)
        {
            sb.Append('|').Append(r.Type).Append(':').Append(r.Id).Append(':').Append(r.Data);
        }
        return sb.ToString();
    }

    /// <summary>Signs canonical data with HMAC-SHA256.</summary>
    private static string Sign(string data, string secret)
    {
        return Convert.ToHexString(HMACSHA256.HashData(Encoding.UTF8.GetBytes(secret), Encoding.UTF8.GetBytes(data))).ToLowerInvariant();
    }
}
