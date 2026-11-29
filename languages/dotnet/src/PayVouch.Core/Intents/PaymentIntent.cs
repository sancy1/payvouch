using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using PayVouch.Core.Security;
using MoneyAmount = PayVouch.Core.Money.Money;

namespace PayVouch.Core.Intents;

/// <summary>Per-intent caps. canonVersion 1 supports maxCaptures only.</summary>
public sealed record IntentLimits(int? MaxCaptures);

/// <summary>
/// Versioned, immutable payment intent. Its canonical digest identifies exactly the instruction.
/// Any critical-field change produces a new version (see <see cref="Revise"/>).
/// </summary>
public sealed partial class PaymentIntent
{
    public const int CanonVersion = 1;
    private const int MaxPurposeLength = 256;
    private const int MaxMetadataBytes = 4096;

    public Guid IntentId { get; }
    public int Version { get; }
    public Guid TenantId { get; }
    public MoneyAmount Amount { get; }
    public string PayerRef { get; }
    public string PayeeRef { get; }
    public string Purpose { get; }
    public IReadOnlyList<string> Methods { get; }
    public DateTimeOffset? ExpiresAt { get; }
    public IntentLimits? Limits { get; }
    public IReadOnlyDictionary<string, JsonElement> Metadata { get; }

    public PaymentIntent(
        Guid intentId, int version, Guid tenantId, MoneyAmount amount,
        string payerRef, string payeeRef, string purpose,
        IReadOnlyList<string> methods, DateTimeOffset? expiresAt,
        IntentLimits? limits, IReadOnlyDictionary<string, JsonElement> metadata)
    {
        if (version < 1) throw new ArgumentException("Version must be positive.", nameof(version));
        if (amount.MinorUnits <= 0)
            throw new ArgumentOutOfRangeException(nameof(amount), "Payment amount must be positive.");
        if (string.IsNullOrWhiteSpace(purpose) || purpose.Length > MaxPurposeLength)
            throw new ArgumentException($"Purpose must be 1-{MaxPurposeLength} characters.", nameof(purpose));
        if (methods.Any(m => string.IsNullOrWhiteSpace(m) || m.Length > 64))
            throw new ArgumentException("Method codes must be 1-64 characters.", nameof(methods));

        IntentId = intentId;
        Version = version;
        TenantId = tenantId;
        Amount = amount;
        PayerRef = payerRef ?? throw new ArgumentNullException(nameof(payerRef));
        PayeeRef = payeeRef ?? throw new ArgumentNullException(nameof(payeeRef));
        Purpose = purpose;
        Methods = methods.ToList().AsReadOnly();
        ExpiresAt = expiresAt?.ToUniversalTime();
        Limits = limits;
        Metadata = new Dictionary<string, JsonElement>(metadata, StringComparer.Ordinal);

        ScreenForSensitiveData();
    }

    /// <summary>Creates version 1 of a new intent.</summary>
    public static PaymentIntent Create(
        Guid tenantId, MoneyAmount amount, string payerRef, string payeeRef, string purpose,
        IReadOnlyList<string> methods, DateTimeOffset? expiresAt = null,
        IntentLimits? limits = null, IReadOnlyDictionary<string, JsonElement>? metadata = null) =>
        new(Guid.CreateVersion7(), 1, tenantId, amount, payerRef, payeeRef, purpose,
            methods, expiresAt, limits, metadata ?? new Dictionary<string, JsonElement>());

    /// <summary>Returns a new version with the given critical fields changed; digest and version change.</summary>
    public PaymentIntent Revise(
        MoneyAmount? amount = null, string? payerRef = null, string? payeeRef = null,
        string? purpose = null, IReadOnlyList<string>? methods = null,
        DateTimeOffset? expiresAt = null, bool clearExpiresAt = false,
        IntentLimits? limits = null, bool clearLimits = false,
        IReadOnlyDictionary<string, JsonElement>? metadata = null) =>
        new(IntentId, Version + 1, TenantId,
            amount ?? Amount, payerRef ?? PayerRef, payeeRef ?? PayeeRef, purpose ?? Purpose,
            methods ?? Methods, clearExpiresAt ? null : expiresAt ?? ExpiresAt,
            clearLimits ? null : limits ?? Limits, metadata ?? Metadata);

    /// <summary>Canonical JSON per RFC 8785 (canonVersion 1).</summary>
    public string ToCanonicalJson()
    {
        var sb = new StringBuilder(512);
        sb.Append("{\"amount\":{\"amountMinor\":");
        CanonicalJson.WriteString(sb, Amount.MinorUnits.ToString(System.Globalization.CultureInfo.InvariantCulture));
        sb.Append(",\"currency\":");
        CanonicalJson.WriteString(sb, Amount.Currency.Code);
        sb.Append("},\"expiresAt\":");
        if (ExpiresAt is null) sb.Append("null");
        else CanonicalJson.WriteString(sb, FormatTimestamp(ExpiresAt.Value));
        sb.Append(",\"intentId\":");
        CanonicalJson.WriteString(sb, IntentId.ToString("D"));
        sb.Append(",\"limits\":");
        if (Limits is null) sb.Append("null");
        else
        {
            sb.Append("{\"maxCaptures\":");
            sb.Append(Limits.MaxCaptures?.ToString(System.Globalization.CultureInfo.InvariantCulture) ?? "null");
            sb.Append('}');
        }
        sb.Append(",\"metadata\":{");
        var firstMeta = true;
        foreach (var kv in Metadata.OrderBy(k => k.Key, StringComparer.Ordinal))
        {
            if (!firstMeta) sb.Append(',');
            firstMeta = false;
            CanonicalJson.WriteString(sb, kv.Key);
            sb.Append(':');
            sb.Append(CanonicalJson.Write(kv.Value));
        }
        sb.Append("},\"methods\":[");
        for (var i = 0; i < Methods.Count; i++)
        {
            if (i > 0) sb.Append(',');
            CanonicalJson.WriteString(sb, Methods[i]);
        }
        sb.Append("],\"payee\":{\"ref\":");
        CanonicalJson.WriteString(sb, PayeeRef);
        sb.Append("},\"payer\":{\"ref\":");
        CanonicalJson.WriteString(sb, PayerRef);
        sb.Append("},\"purpose\":");
        CanonicalJson.WriteString(sb, Purpose);
        sb.Append(",\"tenantId\":");
        CanonicalJson.WriteString(sb, TenantId.ToString("D"));
        sb.Append(",\"version\":").Append(Version);
        sb.Append('}');
        return sb.ToString();
    }

    /// <summary>Lowercase hex SHA-256 of the canonical bytes.</summary>
    public string Digest()
    {
        var bytes = SHA256.HashData(Encoding.UTF8.GetBytes(ToCanonicalJson()));
        return Convert.ToHexString(bytes).ToLowerInvariant();
    }

    private static string FormatTimestamp(DateTimeOffset value)
    {
        var utc = value.ToUniversalTime();
        var baseStr = utc.ToString("yyyy-MM-dd'T'HH:mm:ss", System.Globalization.CultureInfo.InvariantCulture);
        var fraction = utc.Ticks % TimeSpan.TicksPerSecond;
        if (fraction == 0) return baseStr + "Z";
        var fracStr = fraction.ToString("D7", System.Globalization.CultureInfo.InvariantCulture).TrimEnd('0');
        return baseStr + "." + fracStr + "Z";
    }

    private void ScreenForSensitiveData()
    {
        var canonical = ToCanonicalJson();
        if (Encoding.UTF8.GetByteCount(canonical) > MaxMetadataBytes + 2048)
            throw new ArgumentException("Intent exceeds size limits.");
        var metadataCanonical = CanonicalJsonMetadataSize();
        if (metadataCanonical > MaxMetadataBytes)
            throw new ArgumentException("Metadata exceeds 4 KB canonical limit.", nameof(Metadata));
        // Card numbers and key prefixes must never appear in purpose or metadata.
        if (LogRedactor.Redact(Purpose) != Purpose)
            throw new ArgumentException("Purpose contains sensitive data.", nameof(Purpose));
        foreach (var kv in Metadata)
        {
            var rendered = kv.Value.GetRawText();
            if (LogRedactor.Redact(rendered) != rendered)
                throw new ArgumentException($"Metadata key '{kv.Key}' contains sensitive data.", nameof(Metadata));
        }
    }

    private int CanonicalJsonMetadataSize()
    {
        var sb = new StringBuilder();
        sb.Append('{');
        var first = true;
        foreach (var kv in Metadata.OrderBy(k => k.Key, StringComparer.Ordinal))
        {
            if (!first) sb.Append(',');
            first = false;
            CanonicalJson.WriteString(sb, kv.Key);
            sb.Append(':');
            sb.Append(CanonicalJson.Write(kv.Value));
        }
        sb.Append('}');
        return Encoding.UTF8.GetByteCount(sb.ToString());
    }
}
