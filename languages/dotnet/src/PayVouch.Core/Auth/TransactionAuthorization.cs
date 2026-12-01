using System.Security.Cryptography;
using System.Text;

namespace PayVouch.Core.Auth;

/// <summary>Bound fields for transaction authorisation (PV-28).</summary>
public sealed record AuthorizationBinding(
    long AmountMinor,
    string Currency,
    string PayeeRef,
    string MerchantRef,
    string OperationRef);

/// <summary>An authorisation challenge: digest + nonce + expiry.</summary>
public sealed record AuthorizationChallenge(
    string ChallengeId,
    string Digest,
    string Nonce,
    DateTimeOffset ExpiresAt,
    string DisplayedText);

/// <summary>An approval bound to a digest. Single-use nonce.</summary>
public sealed record AuthorizationApproval(
    string ApprovalId,
    string Digest,
    string Nonce,
    DateTimeOffset ApprovedAt,
    DateTimeOffset ExpiresAt,
    bool Used);

/// <summary>
/// Transaction-bound authorisation (PV-28). Binds an approval to the intent digest:
/// amount, currency, payee, merchant, operation and expiry. No approval without expiry.
/// This does not stop a deceived user approving a scam.
/// </summary>
public static class TransactionAuthorization
{
    /// <summary>Computes the intent digest from bound fields.</summary>
    /// <remarks>
    /// Fields are length-prefixed (<c>len:value</c>) so no field content can forge a
    /// delimiter collision. A pipe-joined canonical form would let <c>PayeeRef="a|b"</c>
    /// collide with <c>PayeeRef="a", MerchantRef="b|..."</c>.
    /// </remarks>
    public static string ComputeDigest(AuthorizationBinding binding)
    {
        var sb = new StringBuilder();
        AppendField(sb, binding.AmountMinor.ToString(System.Globalization.CultureInfo.InvariantCulture));
        AppendField(sb, binding.Currency);
        AppendField(sb, binding.PayeeRef);
        AppendField(sb, binding.MerchantRef);
        AppendField(sb, binding.OperationRef);
        return Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(sb.ToString()))).ToLowerInvariant();
    }

    private static void AppendField(StringBuilder sb, string value)
    {
        var bytes = Encoding.UTF8.GetByteCount(value);
        sb.Append(bytes).Append(':').Append(value).Append(';');
    }

    /// <summary>Creates a challenge from the intent digest and a single-use nonce.</summary>
    public static AuthorizationChallenge CreateChallenge(AuthorizationBinding binding, TimeSpan ttl)
    {
        var digest = ComputeDigest(binding);
        var nonce = Guid.NewGuid().ToString("N");
        var displayed = $"Pay {binding.AmountMinor} {binding.Currency} to {binding.PayeeRef} (merchant {binding.MerchantRef})";
        return new AuthorizationChallenge(
            ChallengeId: "auth_" + Guid.NewGuid().ToString("N"),
            Digest: digest,
            Nonce: nonce,
            ExpiresAt: DateTimeOffset.UtcNow + ttl,
            DisplayedText: displayed);
    }

    /// <summary>Creates an approval bound to a challenge. No approval without expiry.</summary>
    public static AuthorizationApproval Approve(AuthorizationChallenge challenge, TimeSpan approvalTtl)
    {
        if (challenge.ExpiresAt <= DateTimeOffset.UtcNow) throw new InvalidOperationException("challenge expired");
        return new AuthorizationApproval(
            ApprovalId: "appr_" + Guid.NewGuid().ToString("N"),
            Digest: challenge.Digest,
            Nonce: challenge.Nonce,
            ApprovedAt: DateTimeOffset.UtcNow,
            ExpiresAt: DateTimeOffset.UtcNow + approvalTtl,
            Used: false);
    }

    /// <summary>
    /// Recomputes before execution: verifies the approval digest matches the current binding,
    /// the nonce is single-use, and the approval is not expired.
    /// </summary>
    public static bool VerifyBeforeExecution(AuthorizationApproval approval, AuthorizationBinding currentBinding, DateTimeOffset now)
    {
        if (approval.Used) return false;
        if (approval.ExpiresAt <= now) return false;
        var currentDigest = ComputeDigest(currentBinding);
        return string.Equals(approval.Digest, currentDigest, StringComparison.Ordinal);
    }

    /// <summary>Marks an approval as used (single-use nonce).</summary>
    public static AuthorizationApproval MarkUsed(AuthorizationApproval approval) => approval with { Used = true };
}
