using System.Security.Cryptography;
using System.Text;

namespace PayVouch.Core.Idempotency;

/// <summary>Validates idempotency keys: 1-200 characters, application-chosen.</summary>
public static class IdempotencyKey
{
    public const int MaxLength = 200;

    public static string Validate(string? key)
    {
        if (string.IsNullOrEmpty(key))
            throw new MissingIdempotencyKeyException();
        if (key.Length > MaxLength)
            throw new ArgumentException($"Idempotency key exceeds {MaxLength} characters.", nameof(key));
        if (key.Any(char.IsControl))
            throw new ArgumentException("Idempotency key contains control characters.", nameof(key));
        return key;
    }
}

/// <summary>400 missing_idempotency_key.</summary>
public sealed class MissingIdempotencyKeyException : Exception
{
    public MissingIdempotencyKeyException() : base("missing_idempotency_key") { }
}

/// <summary>422 idempotency_mismatch: same key, different fingerprint.</summary>
public sealed class IdempotencyMismatchException : Exception
{
    public IdempotencyMismatchException() : base("idempotency_mismatch") { }
}

/// <summary>
/// Fingerprint = lowercase hex SHA-256 of canonical request bytes (JCS rules),
/// covering the operation type and all request fields that affect the money movement.
/// </summary>
public static class IdempotencyFingerprint
{
    public static string Compute(string canonicalRequestJson) =>
        Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(canonicalRequestJson))).ToLowerInvariant();

    /// <summary>
    /// Builds the canonical request form covering every field that affects the money movement
    /// (amount, currency, payer, payee, purpose, methods, tenant, op, idemKey) and returns its
    /// fingerprint. Generated identifiers (intentId, version) are deliberately excluded so that
    /// resubmitting the same request replays instead of mismatching.
    /// </summary>
    public static string ForIntent(string op, PayVouch.Core.Intents.PaymentIntent intent, string idemKey)
    {
        var sb = new StringBuilder(512);
        sb.Append("{\"amount\":{\"amountMinor\":");
        Intents.CanonicalJson.WriteString(sb, intent.Amount.MinorUnits.ToString(System.Globalization.CultureInfo.InvariantCulture));
        sb.Append(",\"currency\":");
        Intents.CanonicalJson.WriteString(sb, intent.Amount.Currency.Code);
        sb.Append("},\"idemKey\":");
        Intents.CanonicalJson.WriteString(sb, idemKey);
        sb.Append(",\"methods\":[");
        var methods = intent.Methods.OrderBy(m => m, StringComparer.Ordinal).ToList();
        for (var i = 0; i < methods.Count; i++)
        {
            if (i > 0) sb.Append(',');
            Intents.CanonicalJson.WriteString(sb, methods[i]);
        }
        sb.Append("],\"op\":");
        Intents.CanonicalJson.WriteString(sb, op);
        sb.Append(",\"payeeRef\":");
        Intents.CanonicalJson.WriteString(sb, intent.PayeeRef);
        sb.Append(",\"payerRef\":");
        Intents.CanonicalJson.WriteString(sb, intent.PayerRef);
        sb.Append(",\"purpose\":");
        Intents.CanonicalJson.WriteString(sb, intent.Purpose);
        sb.Append(",\"tenantId\":");
        Intents.CanonicalJson.WriteString(sb, intent.TenantId.ToString("D"));
        sb.Append('}');
        return Compute(sb.ToString());
    }
}
